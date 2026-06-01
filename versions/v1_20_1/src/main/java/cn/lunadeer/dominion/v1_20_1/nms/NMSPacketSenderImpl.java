package cn.lunadeer.dominion.v1_20_1.nms;

import cn.lunadeer.dominion.nms.NMSPacketSender;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * NMS packet sender implementation for Minecraft 1.20.1.
 * Uses reflection to avoid direct NMS imports.
 *
 * <p>On Paper 1.20.1 (Spigot mappings):
 * <ul>
 *   <li>EntityPlayer has field {@code c} of type PlayerConnection</li>
 *   <li>PlayerConnection has method {@code a(Packet<?>)} for sending packets</li>
 * </ul>
 */
public class NMSPacketSenderImpl implements NMSPacketSender {

    @Override
    public void sendPacket(Player player, Object packet) {
        if (player == null || packet == null) return;
        try {
            // CraftPlayer.getHandle() -> EntityPlayer
            Object entityPlayer = player.getClass().getMethod("getHandle").invoke(player);

            // EntityPlayer.c -> PlayerConnection
            Object connection = null;
            for (String fieldName : new String[]{"c", "connection", "playerConnection", "b"}) {
                try {
                    Field f = entityPlayer.getClass().getField(fieldName);
                    connection = f.get(entityPlayer);
                    break;
                } catch (NoSuchFieldException ignored) {}
            }

            if (connection == null) {
                throw new RuntimeException("Could not find connection field on player handle");
            }

            // Find the send method: void a(Packet<?>) or void send(Packet<?>)
            // Try to match by parameter type (Packet interface)
            Class<?> packetClass = packet.getClass();
            Method sendMethod = null;
            
            // First: look for a method named "a" that takes a supertype of our packet
            for (Method m : connection.getClass().getMethods()) {
                if (m.getParameterCount() == 1 && m.getParameterTypes()[0].isAssignableFrom(packetClass)) {
                    String name = m.getName();
                    if (name.equals("a") || name.equals("send") || name.equals("sendPacket")) {
                        sendMethod = m;
                        break;
                    }
                }
            }

            if (sendMethod != null) {
                sendMethod.invoke(connection, packet);
            } else {
                // Last resort: iterate all methods with 1 param
                for (Method m : connection.getClass().getMethods()) {
                    if (m.getParameterCount() == 1 && m.getParameterTypes()[0].isAssignableFrom(packetClass)) {
                        m.invoke(connection, packet);
                        return;
                    }
                }
                throw new RuntimeException("Could not find send method on connection");
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to send packet: " + e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        }
    }
}
