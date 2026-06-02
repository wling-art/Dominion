package cn.lunadeer.dominion.utils.pui;

import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

/**
 * InventoryHolder implementation for PacketUI containers.
 * <p>
 * This is the key bridge between Bukkit's real container system and our packet UI:
 * Bukkit creates a real server-side container (with proper ack/sync), and we identify
 * our containers via {@code instanceof PacketChestViewHolder} checks in event handlers.
 */
public class PacketChestViewHolder implements InventoryHolder {

    private final Inventory inventory;
    private final PacketChestView view;

    /**
     * Creates a new holder with a Bukkit inventory.
     *
     * @param rows  number of rows (1-6)
     * @param title the inventory title (already processed for color/placeholders)
     * @param view  the PacketChestView that owns this holder
     */
    public PacketChestViewHolder(int rows, String title, PacketChestView view) {
        this.inventory = Bukkit.createInventory(this, rows * 9, title);
        this.view = view;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    /**
     * Gets the PacketChestView that owns this holder.
     *
     * @return the owning view
     */
    public PacketChestView getView() {
        return view;
    }
}
