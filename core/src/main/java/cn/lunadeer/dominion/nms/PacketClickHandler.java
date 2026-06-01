package cn.lunadeer.dominion.nms;

/**
 * Callback interface for handling container click and close events from NMS packets.
 * <p>
 * Used by {@link NMSContainerFactory#registerClickHandler} to intercept
 * {@code ServerboundContainerClickPacket} and {@code ServerboundContainerClosePacket}
 * at the Netty channel level, before they reach the server.
 */
@FunctionalInterface
public interface PacketClickHandler {

    /**
     * Called when a container click packet is intercepted for a packet UI (windowId >= 128).
     *
     * @param windowId the container window ID
     * @param slot     the slot number clicked
     * @param button   the mouse button used
     * @param mode     the click mode (maps to NMS ClickType ordinal: 0=PICKUP, 1=QUICK_MOVE, 2=SWAP, 3=CLONE, 4=THROW, 5=QUICK_CRAFT, 6=PICKUP_ALL)
     */
    void onClick(int windowId, int slot, int button, int mode);

    /**
     * Called when a container close packet is intercepted for a packet UI (windowId >= 128).
     * <p>
     * Default implementation does nothing. Override to perform cleanup when the client closes the UI.
     *
     * @param windowId the container window ID
     */
    default void onClose(int windowId) {
    }
}
