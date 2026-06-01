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
 *
 * <p>On Paper 1.20.1, NMS classes use Spigot (obfuscated) mappings, NOT Mojang mappings.
 * The PluginRemapper rewrites bytecode references in compiled code, but does NOT remap
 * string literals in Class.forName() calls. Therefore, all reflection-based NMS access
 * MUST use the Spigot-mapped class and field names.
 *
 * <p>Additionally, PluginClassLoader blocks direct access to net.minecraft.* classes
 * via Class.forName(). We work around this by using CraftBukkit's ClassLoader.
 */
public class NMSContainerFactoryImpl implements NMSContainerFactory {

    private static final String HANDLER_PREFIX = "dominion_container_";

    // Spigot-mapped class names (Paper 1.20.1)
    private static final String PKT_OPEN_WINDOW = "net.minecraft.network.protocol.game.PacketPlayOutOpenWindow";
    private static final String PKT_WINDOW_ITEMS = "net.minecraft.network.protocol.game.PacketPlayOutWindowItems";
    private static final String PKT_SET_SLOT = "net.minecraft.network.protocol.game.PacketPlayOutSetSlot";
    private static final String PKT_CLOSE_WINDOW_C = "net.minecraft.network.protocol.game.PacketPlayOutCloseWindow";
    private static final String PKT_WINDOW_CLICK = "net.minecraft.network.protocol.game.PacketPlayInWindowClick";
    private static final String PKT_CLOSE_WINDOW_S = "net.minecraft.network.protocol.game.PacketPlayInCloseWindow";
    private static final String CONTAINERS_CLASS = "net.minecraft.world.inventory.Containers";
    private static final String CHAT_COMPONENT_CLASS = "net.minecraft.network.chat.IChatBaseComponent";

    private final Map<UUID, ChannelHandler> clickHandlers = new ConcurrentHashMap<>();

    // ==================== Packet Creation ====================

    @Override
    public Object createOpenScreenPacket(int windowId, ContainerType type, net.kyori.adventure.text.Component title) {
        try {
            Object menuType = mapContainerType(type);
            Object nmsTitle = toNmsComponent(title);
            Class<?> ospClass = loadNmsClass(PKT_OPEN_WINDOW);
            Class<?> containersClass = loadNmsClass(CONTAINERS_CLASS);
            Class<?> chatClass = loadNmsClass(CHAT_COMPONENT_CLASS);
            Constructor<?> ctor = ospClass.getConstructor(int.class, containersClass, chatClass);
            return ctor.newInstance(windowId, menuType, nmsTitle);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create OpenScreenPacket: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Object createContainerSetContentPacket(int windowId, List<org.bukkit.inventory.ItemStack> items) {
        try {
            Object emptyItem = getEmptyItemStack();
            Class<?> itemStackClass = loadNmsClass("net.minecraft.world.item.ItemStack");
            Object nmsItems = createNonNullList(items.size(), emptyItem);

            Method setMethod = nmsItems.getClass().getMethod("set", int.class, Object.class);
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i) != null && !items.get(i).getType().isAir()) {
                    setMethod.invoke(nmsItems, i, toNmsItemStack(items.get(i)));
                }
            }

            Class<?> cscpClass = loadNmsClass(PKT_WINDOW_ITEMS);
            Class<?> nnlClass = loadNmsClass("net.minecraft.core.NonNullList");
            Constructor<?> ctor = cscpClass.getConstructor(int.class, int.class, nnlClass, itemStackClass);
            return ctor.newInstance(windowId, 0, nmsItems, emptyItem);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create ContainerSetContentPacket: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Object createContainerSetSlotPacket(int windowId, int slot, org.bukkit.inventory.ItemStack item) {
        try {
            Object nmsItem = (item == null || item.getType().isAir()) ? getEmptyItemStack() : toNmsItemStack(item);
            Class<?> csspClass = loadNmsClass(PKT_SET_SLOT);
            Class<?> itemStackClass = loadNmsClass("net.minecraft.world.item.ItemStack");
            Constructor<?> ctor = csspClass.getConstructor(int.class, int.class, int.class, itemStackClass);
            return ctor.newInstance(windowId, 0, slot, nmsItem);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create ContainerSetSlotPacket: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public Object createContainerClosePacket(int windowId) {
        try {
            Class<?> ccpClass = loadNmsClass(PKT_CLOSE_WINDOW_C);
            Constructor<?> ctor = ccpClass.getConstructor(int.class);
            return ctor.newInstance(windowId);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create ContainerClosePacket: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    // ==================== Channel Handler Registration ====================

    @Override
    public void registerClickHandler(Player player, PacketClickHandler handler) {
        UUID uuid = player.getUniqueId();
        String handlerName = HANDLER_PREFIX + uuid;

        unregisterClickHandler(player);

        Channel channel = getPlayerChannel(player);
        ChannelHandler nettyHandler = new SimpleChannelInboundHandler<Object>(false) {
            @Override
            protected void channelRead0(ChannelHandlerContext ctx, Object msg) {
                String msgClassName = msg.getClass().getName();
                boolean isClickPacket = msgClassName.equals(PKT_WINDOW_CLICK)
                        || isSubclassOf(msg, PKT_WINDOW_CLICK);
                if (isClickPacket) {
                    try {
                        // Spigot-mapped field names: b=containerId, c=slotNum, d=buttonNum, e=stateId
                        int windowId = getIntField(msg, "b");
                        if (windowId >= 128) {
                            int slot = getIntField(msg, "c");
                            int button = getIntField(msg, "d");
                            int mode = getIntField(msg, "e");
                            handler.onClick(windowId, slot, button, mode);
                            return;
                        }
                    } catch (Exception e) {
                        // Fall through to pass packet
                    }
                }
                boolean isClosePacket = msgClassName.equals(PKT_CLOSE_WINDOW_S)
                        || isSubclassOf(msg, PKT_CLOSE_WINDOW_S);
                if (isClosePacket) {
                    try {
                        // Spigot-mapped field name: a=containerId
                        int windowId = getIntField(msg, "a");
                        if (windowId >= 128) {
                            handler.onClose(windowId);
                            channel.writeAndFlush(createContainerClosePacket(windowId));
                            return;
                        }
                    } catch (Exception e) {
                        // Fall through to pass packet
                    }
                }
                ctx.fireChannelRead(msg);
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
     * Load an NMS class using the CraftBukkit server ClassLoader.
     * On Paper 1.20.1, PluginClassLoader blocks net.minecraft.* classes.
     */
    private static Class<?> loadNmsClass(String className) throws ClassNotFoundException {
        ClassLoader serverCl = org.bukkit.Bukkit.getServer().getClass().getClassLoader();
        try {
            return serverCl.loadClass(className);
        } catch (ClassNotFoundException e) {
            // Fallback: try system classloader
            try {
                return ClassLoader.getSystemClassLoader().loadClass(className);
            } catch (ClassNotFoundException e2) {
                throw e; // throw original
            }
        }
    }

    /**
     * Convert Adventure Component to NMS IChatBaseComponent via reflection.
     */
    private static Object toNmsComponent(net.kyori.adventure.text.Component adventureComponent) {
        try {
            // PaperAdventure.asVanilla() should work on Paper 1.20.1
            Class<?> paperAdventure = Class.forName("io.papermc.paper.adventure.PaperAdventure");
            Method asVanilla = paperAdventure.getMethod("asVanilla", net.kyori.adventure.text.Component.class);
            return asVanilla.invoke(null, adventureComponent);
        } catch (Exception e) {
            // Fallback: use IChatBaseComponent.b(String) for literal component
            try {
                Class<?> chatClass = loadNmsClass(CHAT_COMPONENT_CLASS);
                Method literalMethod = chatClass.getMethod("b", String.class);
                String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(adventureComponent);
                return literalMethod.invoke(null, plain);
            } catch (Exception e2) {
                throw new RuntimeException("Failed to convert Adventure Component to NMS", e2);
            }
        }
    }

    /**
     * Convert Bukkit ItemStack to NMS ItemStack via CraftItemStack.asNMSCopy().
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
     * On Spigot 1.20.1, EMPTY is mapped to field 'b'.
     */
    private static Object getEmptyItemStack() throws Exception {
        Class<?> itemStackClass = loadNmsClass("net.minecraft.world.item.ItemStack");
        // Try Spigot name first, then Mojang name
        try {
            return itemStackClass.getField("b").get(null);
        } catch (NoSuchFieldException e) {
            return itemStackClass.getField("EMPTY").get(null);
        }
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
     * Map ContainerType enum to Spigot-mapped Containers field.
     * Paper 1.20.1 uses single-letter field names: a=9x1, b=9x2, c=9x3, d=9x4, e=9x5, f=9x6
     */
    private static Object mapContainerType(ContainerType type) throws Exception {
        Class<?> containersClass = loadNmsClass(CONTAINERS_CLASS);
        String fieldName = switch (type) {
            case GENERIC_9x1 -> "a";
            case GENERIC_9x2 -> "b";
            case GENERIC_9x3 -> "c";
            case GENERIC_9x4 -> "d";
            case GENERIC_9x5 -> "e";
            case GENERIC_9x6 -> "f";
        };
        return containersClass.getField(fieldName).get(null);
    }

    /**
     * Create an NMS NonNullList with the given size and fill value.
     * On Spigot 1.20.1, withSize(int, E) is mapped to a(int, E).
     */
    private static Object createNonNullList(int size, Object emptyItem) throws Exception {
        Class<?> nnlClass = loadNmsClass("net.minecraft.core.NonNullList");
        // Spigot: method is 'a(int, Object)', Mojang: 'withSize(int, Object)'
        Method withSize = null;
        try {
            withSize = nnlClass.getMethod("a", int.class, Object.class);
        } catch (NoSuchMethodException e) {
            withSize = nnlClass.getMethod("withSize", int.class, Object.class);
        }
        return withSize.invoke(null, size, emptyItem);
    }

    private static int getIntField(Object obj, String fieldName) throws Exception {
        Field f = obj.getClass().getDeclaredField(fieldName);
        f.setAccessible(true);
        return f.getInt(obj);
    }

    private static boolean isSubclassOf(Object obj, String className) {
        try {
            Class<?> target = loadNmsClass(className);
            return target.isInstance(obj);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
