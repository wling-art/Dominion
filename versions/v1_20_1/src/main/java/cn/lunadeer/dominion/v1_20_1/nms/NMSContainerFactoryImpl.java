package cn.lunadeer.dominion.v1_20_1.nms;

import cn.lunadeer.dominion.nms.NMSContainerFactory;
import cn.lunadeer.dominion.nms.PacketClickHandler;
import io.netty.channel.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NMS container factory implementation for Minecraft 1.20.1.
 * Uses reflection to avoid direct NMS imports, fixing NoClassDefFoundError
 * on Paper 1.20.1 where PluginRemapper cannot remap certain NMS classes.
 */
public class NMSContainerFactoryImpl implements NMSContainerFactory {

    private static final String HANDLER_PREFIX = "dominion_container_";

    private static final String CLICK_PACKET_CLASS =
            "net.minecraft.network.protocol.game.ServerboundContainerClickPacket";
    private static final String CLOSE_PACKET_CLASS =
            "net.minecraft.network.protocol.game.ServerboundContainerClosePacket";

    private final Map<UUID, ChannelHandler> clickHandlers = new ConcurrentHashMap<>();

    // ==================== Packet Creation ====================

    @Override
    public Object createOpenScreenPacket(int windowId, ContainerType type, net.kyori.adventure.text.Component title) {
        try {
            Object menuType = mapContainerType(type);
            Object nmsTitle = toNmsComponent(title);
            Class<?> ospClass = Class.forName("net.minecraft.network.protocol.game.ClientboundOpenScreenPacket");
            Constructor<?> ctor = ospClass.getConstructor(int.class,
                    Class.forName("net.minecraft.world.inventory.MenuType"),
                    Class.forName("net.minecraft.network.chat.Component"));
            return ctor.newInstance(windowId, menuType, nmsTitle);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create OpenScreenPacket", e);
        }
    }

    @Override
    public Object createContainerSetContentPacket(int windowId, List<org.bukkit.inventory.ItemStack> items) {
        try {
            Object emptyItem = getEmptyItemStack();
            Class<?> itemStackClass = Class.forName("net.minecraft.world.item.ItemStack");
            Object nmsItems = createNonNullList(items.size(), emptyItem);

            // Get NonNullList.set(int, Object) to populate items
            Method setMethod = nmsItems.getClass().getMethod("set", int.class, Object.class);
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i) != null && !items.get(i).getType().isAir()) {
                    setMethod.invoke(nmsItems, i, toNmsItemStack(items.get(i)));
                }
            }

            Class<?> cscpClass = Class.forName("net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket");
            Constructor<?> ctor = cscpClass.getConstructor(int.class, int.class,
                    Class.forName("net.minecraft.core.NonNullList"), itemStackClass);
            return ctor.newInstance(windowId, 0, nmsItems, emptyItem);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create ContainerSetContentPacket", e);
        }
    }

    @Override
    public Object createContainerSetSlotPacket(int windowId, int slot, org.bukkit.inventory.ItemStack item) {
        try {
            Object nmsItem = (item == null || item.getType().isAir()) ? getEmptyItemStack() : toNmsItemStack(item);
            Class<?> csspClass = Class.forName("net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket");
            Class<?> itemStackClass = Class.forName("net.minecraft.world.item.ItemStack");
            Constructor<?> ctor = csspClass.getConstructor(int.class, int.class, int.class, itemStackClass);
            return ctor.newInstance(windowId, 0, slot, nmsItem);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create ContainerSetSlotPacket", e);
        }
    }

    @Override
    public Object createContainerClosePacket(int windowId) {
        try {
            Class<?> ccpClass = Class.forName("net.minecraft.network.protocol.game.ClientboundContainerClosePacket");
            Constructor<?> ctor = ccpClass.getConstructor(int.class);
            return ctor.newInstance(windowId);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create ContainerClosePacket", e);
        }
    }

    // ==================== Channel Handler Registration ====================

    @Override
    public void registerClickHandler(Player player, PacketClickHandler handler) {
        UUID uuid = player.getUniqueId();
        String handlerName = HANDLER_PREFIX + uuid;

        // Unregister existing handler first
        unregisterClickHandler(player);

        Channel channel = getPlayerChannel(player);
        ChannelHandler nettyHandler = new SimpleChannelInboundHandler<Object>(false) {
            @Override
            protected void channelRead0(ChannelHandlerContext ctx, Object msg) {
                String msgClassName = msg.getClass().getName();
                boolean isClickPacket = msgClassName.equals(CLICK_PACKET_CLASS)
                        || isSubclassOf(msg, CLICK_PACKET_CLASS);
                if (isClickPacket) {
                    try {
                        int windowId = getIntField(msg, "containerId");
                        if (windowId >= 128) {
                            int slot = getIntField(msg, "slotNum");
                            int button = getIntField(msg, "buttonNum");
                            int mode = getIntField(msg, "clickType");
                            handler.onClick(windowId, slot, button, mode);
                            return; // consume packet
                        }
                    } catch (Exception e) {
                        // Fall through to pass packet
                    }
                }
                boolean isClosePacket = msgClassName.equals(CLOSE_PACKET_CLASS)
                        || isSubclassOf(msg, CLOSE_PACKET_CLASS);
                if (isClosePacket) {
                    try {
                        int windowId = getIntField(msg, "containerId");
                        if (windowId >= 128) {
                            handler.onClose(windowId);
                            // Send close response as required by protocol
                            channel.writeAndFlush(createContainerClosePacket(windowId));
                            return; // consume packet
                        }
                    } catch (Exception e) {
                        // Fall through to pass packet
                    }
                }
                ctx.fireChannelRead(msg); // pass through
            }
        };

        channel.pipeline().addBefore("packet_handler", handlerName, nettyHandler);
        clickHandlers.put(uuid, nettyHandler);
    }

    @Override
    public void unregisterClickHandler(Player player) {
        UUID uuid = player.getUniqueId();
        String handlerName = HANDLER_PREFIX + uuid;
        ChannelHandler handler = clickHandlers.remove(uuid);
        if (handler != null) {
            Channel channel = getPlayerChannel(player);
            if (channel.isActive() && channel.pipeline().get(handlerName) != null) {
                channel.pipeline().remove(handler);
            }
        }
    }

    // ==================== Reflection Helpers ====================

    /**
     * Convert Adventure Component to NMS Component via reflection.
     */
    private static Object toNmsComponent(net.kyori.adventure.text.Component adventureComponent) {
        try {
            // Paper 1.20.1 has PaperAdventure utility class
            Class<?> paperAdventure = Class.forName("io.papermc.paper.adventure.PaperAdventure");
            Method asVanilla = paperAdventure.getMethod("asVanilla", net.kyori.adventure.text.Component.class);
            return asVanilla.invoke(null, adventureComponent);
        } catch (Exception e) {
            // Fallback: serialize to plain text and create literal Component
            try {
                Class<?> componentClass = Class.forName("net.minecraft.network.chat.Component");
                Method literal = componentClass.getMethod("literal", String.class);
                String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(adventureComponent);
                return literal.invoke(null, plain);
            } catch (Exception e2) {
                throw new RuntimeException("Failed to convert Adventure Component to NMS", e2);
            }
        }
    }

    /**
     * Convert Bukkit ItemStack to NMS ItemStack via reflection.
     */
    private static Object toNmsItemStack(org.bukkit.inventory.ItemStack itemStack) {
        try {
            String cbPkg = Bukkit.getServer().getClass().getPackage().getName();
            Class<?> cls = Class.forName(cbPkg + ".inventory.CraftItemStack");
            return cls.getMethod("asNMSCopy", org.bukkit.inventory.ItemStack.class).invoke(null, itemStack);
        } catch (Exception e) {
            throw new RuntimeException("Failed to convert ItemStack to NMS", e);
        }
    }

    /**
     * Get NMS ItemStack.EMPTY via reflection.
     */
    private static Object getEmptyItemStack() throws Exception {
        Class<?> itemStackClass = Class.forName("net.minecraft.world.item.ItemStack");
        return itemStackClass.getField("EMPTY").get(null);
    }

    /**
     * Get the player's Netty channel via reflection.
     */
    private Channel getPlayerChannel(Player player) {
        try {
            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            Object connection = handle.getClass().getField("connection").get(handle);
            Object innerConnection = connection.getClass().getField("connection").get(connection);
            return (Channel) innerConnection.getClass().getField("channel").get(innerConnection);
        } catch (Exception e) {
            throw new RuntimeException("Failed to get player channel via reflection", e);
        }
    }

    /**
     * Map ContainerType enum to NMS MenuType field via reflection.
     */
    private static Object mapContainerType(ContainerType type) throws Exception {
        Class<?> menuTypeClass = Class.forName("net.minecraft.world.inventory.MenuType");
        String fieldName = switch (type) {
            case GENERIC_9x1 -> "GENERIC_9x1";
            case GENERIC_9x2 -> "GENERIC_9x2";
            case GENERIC_9x3 -> "GENERIC_9x3";
            case GENERIC_9x4 -> "GENERIC_9x4";
            case GENERIC_9x5 -> "GENERIC_9x5";
            case GENERIC_9x6 -> "GENERIC_9x6";
        };
        return menuTypeClass.getField(fieldName).get(null);
    }

    /**
     * Create an NMS NonNullList with the given size and fill value via reflection.
     */
    private static Object createNonNullList(int size, Object emptyItem) throws Exception {
        Class<?> nnlClass = Class.forName("net.minecraft.core.NonNullList");
        Method withSize = nnlClass.getMethod("withSize", int.class, Object.class);
        return withSize.invoke(null, size, emptyItem);
    }

    private static int getIntField(Object obj, String fieldName) throws Exception {
        Field f = obj.getClass().getDeclaredField(fieldName);
        f.setAccessible(true);
        return f.getInt(obj);
    }

    private static boolean isSubclassOf(Object obj, String className) {
        try {
            Class<?> target = Class.forName(className);
            return target.isInstance(obj);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
