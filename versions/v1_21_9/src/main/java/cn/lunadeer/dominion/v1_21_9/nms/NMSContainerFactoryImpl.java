package cn.lunadeer.dominion.v1_21_9.nms;

import cn.lunadeer.dominion.nms.NMSContainerFactory;
import cn.lunadeer.dominion.nms.PacketClickHandler;
import io.netty.channel.*;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NMS container factory implementation for Minecraft 1.21.9.
 */
public class NMSContainerFactoryImpl implements NMSContainerFactory {

    private static final String HANDLER_PREFIX = "dominion_container_";

    private final Map<UUID, ChannelHandler> clickHandlers = new ConcurrentHashMap<>();

    // ==================== Packet Creation ====================

    @Override
    public Object createOpenScreenPacket(int windowId, ContainerType type, net.kyori.adventure.text.Component title) {
        MenuType<?> menuType = mapContainerType(type);
        Component nmsTitle = toNmsComponent(title);
        return new ClientboundOpenScreenPacket(windowId, menuType, nmsTitle);
    }

    @Override
    public Object createContainerSetContentPacket(int windowId, List<org.bukkit.inventory.ItemStack> items) {
        NonNullList<ItemStack> nmsItems = NonNullList.withSize(items.size(), ItemStack.EMPTY);
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) != null && !items.get(i).getType().isAir()) {
                nmsItems.set(i, toNmsItemStack(items.get(i)));
            }
        }
        return new ClientboundContainerSetContentPacket(windowId, 0, nmsItems, ItemStack.EMPTY);
    }

    @Override
    public Object createContainerSetSlotPacket(int windowId, int slot, org.bukkit.inventory.ItemStack item) {
        ItemStack nmsItem = (item == null || item.getType().isAir()) ? ItemStack.EMPTY : toNmsItemStack(item);
        return new ClientboundContainerSetSlotPacket(windowId, 0, slot, nmsItem);
    }

    @Override
    public Object createContainerClosePacket(int windowId) {
        return new ClientboundContainerClosePacket(windowId);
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
                if (msg instanceof ServerboundContainerClickPacket clickPacket) {
                    try {
                        int windowId = getIntField(clickPacket, "containerId");
                        if (windowId >= 128) {
                            int slot = getIntField(clickPacket, "slotNum");
                            int button = getIntField(clickPacket, "buttonNum");
                            int mode = getIntField(clickPacket, "clickType");
                            handler.onClick(windowId, slot, button, mode);
                            return; // consume packet
                        }
                    } catch (Exception e) {
                        // Fall through to pass packet
                    }
                }
                if (msg instanceof ServerboundContainerClosePacket closePacket) {
                    try {
                        int windowId = getIntField(closePacket, "containerId");
                        if (windowId >= 128) {
                            handler.onClose(windowId);
                            channel.writeAndFlush(new ClientboundContainerClosePacket(windowId));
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

    // ==================== CraftBukkit Reflection Helpers ====================

    private static ServerPlayer getServerPlayer(Player player) {
        try {
            return (ServerPlayer) player.getClass().getMethod("getHandle").invoke(player);
        } catch (Exception e) {
            throw new RuntimeException("Failed to get ServerPlayer handle", e);
        }
    }

    private Channel getPlayerChannel(Player player) {
        return getServerPlayer(player).connection.connection.channel;
    }

    private static Component toNmsComponent(net.kyori.adventure.text.Component adventureComponent) {
        try {
            Class<?> paperAdventure = Class.forName("io.papermc.paper.adventure.PaperAdventure");
            java.lang.reflect.Method asVanilla = paperAdventure.getMethod("asVanilla", net.kyori.adventure.text.Component.class);
            return (Component) asVanilla.invoke(null, adventureComponent);
        } catch (Exception e) {
            String json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(adventureComponent);
            Component result = Component.Serializer.fromJson(json);
            if (result == null) {
                result = Component.literal(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(adventureComponent));
            }
            return result;
        }
    }

    private static ItemStack toNmsItemStack(org.bukkit.inventory.ItemStack itemStack) {
        try {
            String cbPkg = Bukkit.getServer().getClass().getPackage().getName();
            Class<?> cls = Class.forName(cbPkg + ".inventory.CraftItemStack");
            return (ItemStack) cls.getMethod("asNMSCopy", org.bukkit.inventory.ItemStack.class).invoke(null, itemStack);
        } catch (Exception e) {
            throw new RuntimeException("Failed to convert ItemStack to NMS", e);
        }
    }

    private static int getIntField(Object obj, String fieldName) throws Exception {
        Field f = obj.getClass().getDeclaredField(fieldName);
        f.setAccessible(true);
        return f.getInt(obj);
    }

    private static MenuType<?> mapContainerType(ContainerType type) {
        return switch (type) {
            case GENERIC_9x1 -> MenuType.GENERIC_9x1;
            case GENERIC_9x2 -> MenuType.GENERIC_9x2;
            case GENERIC_9x3 -> MenuType.GENERIC_9x3;
            case GENERIC_9x4 -> MenuType.GENERIC_9x4;
            case GENERIC_9x5 -> MenuType.GENERIC_9x5;
            case GENERIC_9x6 -> MenuType.GENERIC_9x6;
        };
    }
}
