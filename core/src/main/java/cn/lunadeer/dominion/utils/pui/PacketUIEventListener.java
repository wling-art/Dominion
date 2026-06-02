package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.utils.XLogger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Bukkit event listener for PacketUI container interactions.
 * <p>
 * Replaces the Netty channel handler approach: instead of intercepting raw NMS packets,
 * we use Bukkit's standard event system. This ensures proper protocol handling (ack,
 * state sync, item slot protection) by the vanilla server handler.
 * <p>
 * Key design decisions:
 * <ul>
 *   <li>{@code InventoryClickEvent} uses {@code LOWEST} priority to ensure we cancel
 *       before other plugins can interfere.</li>
 *   <li>Clicks on the player's backpack area (rawSlot >= container size) are ignored.</li>
 *   <li>Container identification uses {@code instanceof PacketChestViewHolder} — this is
 *       how we distinguish our UIs from real server containers.</li>
 * </ul>
 */
public class PacketUIEventListener implements Listener {

    /**
     * Handles inventory click events for PacketUI containers.
     * <p>
     * Always cancels the event to prevent items from being moved.
     * Dispatches clicks to the appropriate button handler.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof PacketChestViewHolder holder)) return;

        // Always cancel — prevent items from being taken/moved
        event.setCancelled(true);

        int slot = event.getRawSlot();
        if (slot < 0 || slot >= holder.getInventory().getSize()) return; // Clicked player backpack area

        PacketChestView view = holder.getView();
        if (view == null || !view.isOpen()) return;

        PacketButton btn = view.getButtons().get(slot);
        if (btn != null) {
            try {
                btn.onClick(event.getClick());
            } catch (Exception e) {
                XLogger.error("Error handling click in PacketUI: {0}", e.getMessage());
            }
        }
    }

    /**
     * Handles inventory close events for PacketUI containers.
     * <p>
     * Marks the view as closed and unregisters it from the manager.
     */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof PacketChestViewHolder holder)) return;

        PacketChestView view = holder.getView();
        if (view != null) {
            view.setOpen(false);
            PacketUIManager.getInstance().unregister((Player) event.getPlayer());
        }
    }

    /**
     * Handles player quit to clean up any open PacketUI views.
     * <p>
     * Note: PacketUIManager.onPlayerQuit already handles this cleanup,
     * so this is a safety net in case the manager's handler doesn't fire.
     */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        // PacketUIManager already handles this, but we ensure cleanup
        PacketUIManager.getInstance().unregister(event.getPlayer());
    }
}
