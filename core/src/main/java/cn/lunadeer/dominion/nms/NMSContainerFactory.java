package cn.lunadeer.dominion.nms;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Factory interface for creating NMS container packets to implement packet-based UIs.
 * <p>
 * Packet UIs work by sending raw container packets to the client without any server-side inventory.
 * The client believes it has a real container open, but all click/close events are intercepted
 * at the Netty channel level and handled by a {@link PacketClickHandler}.
 * <p>
 * Version-specific implementations handle NMS differences across Minecraft versions.
 * Use {@link NMSManager#getContainerFactory()} to obtain the current implementation.
 */
public interface NMSContainerFactory {

    /**
     * Create a {@code ClientboundOpenScreenPacket} to open a container UI on the client.
     *
     * @param windowId the window ID for this container (use >= 128 for packet UIs)
     * @param type     the container type (determines the UI layout)
     * @param title    the title displayed on the container (Adventure Component)
     * @return the NMS packet object
     */
    Object createOpenScreenPacket(int windowId, ContainerType type, Component title);

    /**
     * Create a {@code ClientboundContainerSetContentPacket} to set all items in a container.
     *
     * @param windowId the window ID
     * @param items    the list of Bukkit ItemStacks to display (size determines slot count)
     * @return the NMS packet object
     */
    Object createContainerSetContentPacket(int windowId, List<ItemStack> items);

    /**
     * Create a {@code ClientboundContainerSetSlotPacket} to update a single slot.
     *
     * @param windowId the window ID
     * @param slot     the slot index to update
     * @param item     the Bukkit ItemStack to set
     * @return the NMS packet object
     */
    Object createContainerSetSlotPacket(int windowId, int slot, ItemStack item);

    /**
     * Create a {@code ClientboundContainerClosePacket} to close a container UI.
     *
     * @param windowId the window ID to close
     * @return the NMS packet object
     */
    Object createContainerClosePacket(int windowId);

    /**
     * Register a click handler for a player's channel pipeline.
     * <p>
     * Intercepts {@code ServerboundContainerClickPacket} and {@code ServerboundContainerClosePacket}
     * for container window IDs >= 128. Clicked packets are consumed (not forwarded to the server)
     * and the appropriate handler method is called.
     * <p>
     * When a close packet is intercepted, a {@code ClientboundContainerClosePacket} is automatically
     * sent back to the client as required by the protocol.
     *
     * @param player  the player to register the handler for
     * @param handler the click/close handler
     */
    void registerClickHandler(Player player, PacketClickHandler handler);

    /**
     * Unregister the click handler for a player's channel pipeline.
     *
     * @param player the player to unregister the handler for
     */
    void unregisterClickHandler(Player player);

    /**
     * Container type enum mapping to NMS {@code MenuType}.
     * <p>
     * Each type corresponds to a chest-like container with different row counts.
     */
    enum ContainerType {
        GENERIC_9x1,
        GENERIC_9x2,
        GENERIC_9x3,
        GENERIC_9x4,
        GENERIC_9x5,
        GENERIC_9x6
    }
}
