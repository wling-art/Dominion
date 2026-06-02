package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.utils.ColorParser;
import cn.lunadeer.dominion.utils.Notification;
import cn.lunadeer.dominion.utils.XLogger;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.lunadeer.dominion.managers.HooksManager.setPlaceholder;

/**
 * Packet-based chest view that uses Bukkit's real container API.
 * <p>
 * Instead of sending raw NMS packets and intercepting clicks at the Netty level,
 * this uses Bukkit's {@link org.bukkit.inventory.InventoryHolder} system to create
 * a real server-side container. This lets vanilla handlers manage all protocol details
 * (ack, state sync, item slot protection).
 * <p>
 * Click and close events are handled by {@link PacketUIEventListener} via
 * Bukkit's {@link org.bukkit.event.inventory.InventoryClickEvent} and
 * {@link org.bukkit.event.inventory.InventoryCloseEvent}.
 */
public class PacketChestView {

    private static ItemStack PLACEHOLDER_ITEM;

    static {
        PLACEHOLDER_ITEM = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta meta = PLACEHOLDER_ITEM.getItemMeta();
        meta.setDisplayName(" ");
        PLACEHOLDER_ITEM.setItemMeta(meta);
    }

    protected final Player player;
    private String title;
    protected String layout = "";
    protected final Map<Integer, PacketButton> buttons = new HashMap<>();
    protected PacketChestViewHolder holder;
    private boolean isOpen = false;

    public PacketChestView(@NotNull Player player) {
        this.player = player;
        this.title = "Default Title";
    }

    // === Layout (compatible with existing ChestView API) ===

    /**
     * Sets the layout from a list of strings, each representing a row.
     *
     * @param layout a list of 9-character strings (up to 6 rows)
     * @return this view for method chaining
     */
    public PacketChestView setLayout(@NotNull List<String> layout) {
        StringBuilder builder = new StringBuilder();
        if (layout.isEmpty()) {
            throw new IllegalArgumentException("Layout cannot be empty.");
        }
        for (String row : layout) {
            builder.append(row);
        }
        return setLayout(builder.toString());
    }

    /**
     * Sets the layout from a variable number of string rows.
     *
     * @param layout rows of 9-character strings
     * @return this view for method chaining
     */
    public PacketChestView setLayout(@NotNull String... layout) {
        return setLayout(String.join("", layout));
    }

    /**
     * Sets the layout from a single concatenated string.
     *
     * @param layout a string whose length is a multiple of 9 (up to 54)
     * @return this view for method chaining
     */
    public PacketChestView setLayout(@NotNull String layout) {
        if (layout.isEmpty()) {
            throw new IllegalArgumentException("Layout cannot be empty.");
        }
        if (layout.length() % 9 != 0) {
            throw new IllegalArgumentException("Layout must be a multiple of 9 characters.");
        }
        if (layout.length() / 9 > 6) {
            throw new IllegalArgumentException("Layout cannot have more than 6 rows.");
        }
        this.layout = layout;
        return this;
    }

    /**
     * Sets the title of the view.
     *
     * @param title the title string
     * @return this view for method chaining
     */
    public PacketChestView setTitle(@NotNull String title) {
        if (title.isEmpty()) {
            throw new IllegalArgumentException("Title cannot be null or empty.");
        }
        this.title = title;
        return this;
    }

    // === Buttons (compatible with existing ChestView API) ===

    /**
     * Sets a button at all positions matching the given symbol in the layout.
     *
     * @param symbol the character to match in the layout
     * @param button the button to place
     * @return this view for method chaining
     */
    public PacketChestView setButton(char symbol, @NotNull PacketButton button) {
        if (layout.isEmpty()) {
            throw new IllegalStateException("Layout must be set before adding buttons with symbols.");
        }
        for (int i = 0; i < layout.length(); i++) {
            if (layout.charAt(i) == symbol) {
                setButton(i, button);
            }
        }
        return this;
    }

    /**
     * Sets a button at a specific slot index.
     *
     * @param slot   the slot index (0-53)
     * @param button the button to place
     * @return this view for method chaining
     */
    public PacketChestView setButton(int slot, @NotNull PacketButton button) {
        if (slot < 0 || slot >= 54) {
            throw new IllegalArgumentException("Slot must be between 0 and 53.");
        }
        buttons.put(slot, button);
        return this;
    }

    /**
     * Removes a button from a specific slot.
     *
     * @param slot the slot index
     * @return this view for method chaining
     */
    public PacketChestView removeButton(int slot) {
        buttons.remove(slot);
        return this;
    }

    /**
     * Clears all buttons from this view.
     *
     * @return this view for method chaining
     */
    public PacketChestView clearButtons() {
        buttons.clear();
        return this;
    }

    /**
     * Clears the layout string.
     *
     * @return this view for method chaining
     */
    public PacketChestView clearLayout() {
        layout = "";
        return this;
    }

    // === Container Operations (Bukkit Inventory API) ===

    /**
     * Opens the view for the player using a real Bukkit container.
     * <p>
     * Creates a {@link PacketChestViewHolder} with a Bukkit Inventory,
     * fills it with buttons, and opens it via {@code player.openInventory()}.
     * The vanilla server handler manages all protocol details (ack, state sync).
     */
    public void open() {
        try {
            int rows = layout.isEmpty() ? 6 : layout.length() / 9;
            String processedTitle = setPlaceholder(player, title);
            processedTitle = ColorParser.getBukkitType(processedTitle);

            // Create real Bukkit container
            holder = new PacketChestViewHolder(rows, processedTitle, this);
            Inventory inv = holder.getInventory();

            // Fill items
            for (int i = 0; i < inv.getSize(); i++) {
                PacketButton btn = buttons.get(i);
                if (btn != null) {
                    inv.setItem(i, btn.build(player));
                } else {
                    inv.setItem(i, PLACEHOLDER_ITEM.clone());
                }
            }

            // Open container — vanilla handler handles all protocol details
            player.openInventory(holder.getInventory());

            isOpen = true;
            PacketUIManager.getInstance().register(this);
        } catch (Exception e) {
            XLogger.error("Failed to open PacketChestView for {0}: {1}", player.getName(), e.getMessage());
            Notification.error(player, e);
        }
    }

    /**
     * Refreshes all items in the view.
     * <p>
     * Bukkit's {@code Inventory.setItem()} automatically syncs to the client.
     * No manual NMS packet sending needed.
     */
    public void refresh() {
        if (!isOpen || holder == null) {
            XLogger.debug("Cannot refresh closed PacketChestView for {0}", player.getName());
            return;
        }
        Inventory inv = holder.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            PacketButton btn = buttons.get(i);
            if (btn != null) {
                inv.setItem(i, btn.build(player));
            } else {
                inv.setItem(i, PLACEHOLDER_ITEM.clone());
            }
        }
    }

    /**
     * Updates a single slot without re-sending all items.
     *
     * @param slot   the slot index to update
     * @param button the new button (or null to clear)
     */
    public void updateSlot(int slot, @Nullable PacketButton button) {
        if (button != null) {
            buttons.put(slot, button);
        } else {
            buttons.remove(slot);
        }
        if (holder != null) {
            Inventory inv = holder.getInventory();
            if (slot >= 0 && slot < inv.getSize()) {
                inv.setItem(slot, button != null ? button.build(player) : PLACEHOLDER_ITEM.clone());
            }
        }
    }

    /**
     * Closes the view using the Bukkit API.
     * <p>
     * Only closes if the player's current top inventory is our holder,
     * to avoid closing a different inventory that may have been opened in the meantime.
     */
    public void close() {
        if (!isOpen) return;
        try {
            if (holder != null
                    && player.getOpenInventory().getTopInventory().getHolder() == holder) {
                player.closeInventory();
            }
        } catch (Exception e) {
            XLogger.debug("Error closing PacketChestView: {0}", e.getMessage());
        }
        isOpen = false;
        PacketUIManager.getInstance().unregister(player);
    }

    // === Internal Methods ===

    /**
     * Builds the complete item list for populating the inventory.
     * Fills slots according to layout, placing buttons where specified
     * and PLACEHOLDER_ITEM for empty slots.
     */
    protected List<ItemStack> buildItemList() {
        int totalSlots = layout.isEmpty() ? 54 : layout.length();
        List<ItemStack> items = new ArrayList<>(totalSlots);
        for (int i = 0; i < totalSlots; i++) {
            PacketButton btn = buttons.get(i);
            if (btn != null) {
                items.add(btn.build(player));
            } else {
                items.add(PLACEHOLDER_ITEM.clone());
            }
        }
        return items;
    }

    // === Getters / Setters ===

    public Player getPlayer() {
        return player;
    }

    public boolean isOpen() {
        return isOpen;
    }

    /**
     * Sets the open state. Used by {@link PacketUIEventListener} when handling close events.
     *
     * @param open whether the view is open
     */
    public void setOpen(boolean open) {
        this.isOpen = open;
    }

    public String getTitle() {
        return title;
    }

    public String getLayout() {
        return layout;
    }

    public Map<Integer, PacketButton> getButtons() {
        return buttons;
    }

    /**
     * Gets the holder for this view, or null if not yet opened.
     *
     * @return the PacketChestViewHolder, or null
     */
    @Nullable
    public PacketChestViewHolder getHolder() {
        return holder;
    }
}
