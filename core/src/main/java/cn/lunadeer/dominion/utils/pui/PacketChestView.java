package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.nms.NMSContainerFactory;
import cn.lunadeer.dominion.nms.NMSManager;
import cn.lunadeer.dominion.nms.NMSPacketSender;
import cn.lunadeer.dominion.nms.PacketClickHandler;
import cn.lunadeer.dominion.utils.ColorParser;
import cn.lunadeer.dominion.utils.Notification;
import cn.lunadeer.dominion.utils.XLogger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static cn.lunadeer.dominion.managers.HooksManager.setPlaceholder;

/**
 * Packet-based chest view that uses NMS packets instead of Bukkit inventory.
 * <p>
 * This eliminates server-side inventory allocation, reducing overhead for
 * large numbers of concurrent UIs. The client sees a real container, but all
 * interactions are intercepted at the Netty channel level.
 * <p>
 * Replaces {@link cn.lunadeer.dominion.utils.scui.ChestView}.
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
    protected final int windowId;
    private String title;
    protected String layout = "";
    protected final Map<Integer, PacketButton> buttons = new HashMap<>();
    private boolean isOpen = false;

    public PacketChestView(@NotNull Player player, int windowId) {
        this.player = player;
        this.windowId = windowId;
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

    // === Packet Operations ===

    /**
     * Opens the view for the player by sending NMS packets.
     * <p>
     * Sends OpenScreenPacket followed by ContainerSetContentPacket.
     * Registers a click handler on the player's Netty channel.
     */
    public void open() {
        NMSContainerFactory factory = NMSManager.instance().getContainerFactory();
        NMSPacketSender sender = NMSManager.instance().getPacketSender();

        try {
            // 1. Resolve container type from layout rows
            NMSContainerFactory.ContainerType type = resolveContainerType();

            // 2. Process title
            String processedTitle = setPlaceholder(player, title);
            processedTitle = ColorParser.getBukkitType(processedTitle);

            // 3. Send OpenScreenPacket
            sender.sendPacket(player, factory.createOpenScreenPacket(windowId, type,
                    net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(processedTitle)));

            // 4. Build item list and send ContainerSetContentPacket
            List<ItemStack> items = buildItemList();
            sender.sendPacket(player, factory.createContainerSetContentPacket(windowId, items));

            // 5. Register click handler (with onClose for proper cleanup)
            factory.registerClickHandler(player, new PacketClickHandler() {
                @Override
                public void onClick(int windowId, int slot, int button, int mode) {
                    handleClick(windowId, slot, button, mode);
                }

                @Override
                public void onClose(int windowId) {
                    handleClose(windowId);
                }
            });

            isOpen = true;
            PacketUIManager.getInstance().register(this);
        } catch (Exception e) {
            XLogger.error("Failed to open PacketChestView for {0}: {1}", player.getName(), e.getMessage());
            Notification.error(player, e);
        }
    }

    /**
     * Refreshes the view without re-sending OpenScreenPacket (zero-flash).
     * Only sends ContainerSetContentPacket to update items.
     */
    public void refresh() {
        if (!isOpen) {
            XLogger.debug("Cannot refresh closed PacketChestView for {0}", player.getName());
            return;
        }
        try {
            List<ItemStack> items = buildItemList();
            NMSManager.instance().getPacketSender().sendPacket(player,
                    NMSManager.instance().getContainerFactory().createContainerSetContentPacket(windowId, items));
        } catch (Exception e) {
            XLogger.error("Failed to refresh PacketChestView for {0}: {1}", player.getName(), e.getMessage());
        }
    }

    /**
     * Updates a single slot without re-sending all items.
     *
     * @param slot   the slot index to update
     * @param button the new button (or null to clear)
     */
    public void updateSlot(int slot, PacketButton button) {
        if (button != null) {
            buttons.put(slot, button);
        } else {
            buttons.remove(slot);
        }
        ItemStack item = (button != null) ? buildItem(button) : PLACEHOLDER_ITEM.clone();
        NMSManager.instance().getPacketSender().sendPacket(player,
                NMSManager.instance().getContainerFactory().createContainerSetSlotPacket(windowId, slot, item));
    }

    /**
     * Closes the view by sending a close packet and cleaning up.
     */
    public void close() {
        if (!isOpen) return;
        try {
            NMSManager.instance().getContainerFactory().unregisterClickHandler(player);
            NMSManager.instance().getPacketSender().sendPacket(player,
                    NMSManager.instance().getContainerFactory().createContainerClosePacket(windowId));
        } catch (Exception e) {
            XLogger.debug("Error closing PacketChestView: {0}", e.getMessage());
        }
        isOpen = false;
        PacketUIManager.getInstance().unregister(player);
    }

    // === Internal Methods ===

    /**
     * Handles click events from the Netty channel handler.
     * Maps raw NMS click data to Bukkit ClickType and dispatches to the button.
     */
    protected void handleClick(int windowId, int slot, int button, int mode) {
        if (windowId != this.windowId) return;
        PacketButton btn = buttons.get(slot);
        if (btn != null) {
            ClickType clickType = mapClickType(button, mode);
            btn.onClick(clickType);
        }
        // Always refresh after click to acknowledge the click packet and restore
        // client-side container state. This fixes two issues:
        // 1. Clicks appearing unresponsive (client waits for server ack)
        // 2. Items appearing takeable from the UI (cursor not cleared)
        // The refresh() sends ContainerSetContentPacket with EMPTY carried item,
        // which clears the cursor and resyncs the container state.
        refresh();
    }

    /**
     * Handles close events from the Netty channel handler.
     */
    protected void handleClose(int windowId) {
        if (windowId != this.windowId) return;
        isOpen = false;
        PacketUIManager.getInstance().unregister(player);
    }

    /**
     * Builds the complete item list for ContainerSetContentPacket.
     * Fills slots according to layout, placing buttons where specified
     * and PLACEHOLDER_ITEM for empty slots.
     */
    protected List<ItemStack> buildItemList() {
        int totalSlots = layout.isEmpty() ? 54 : layout.length();
        List<ItemStack> items = new ArrayList<>(totalSlots);
        for (int i = 0; i < totalSlots; i++) {
            PacketButton btn = buttons.get(i);
            if (btn != null) {
                items.add(buildItem(btn));
            } else {
                items.add(PLACEHOLDER_ITEM.clone());
            }
        }
        return items;
    }

    /**
     * Builds a single button's ItemStack with compatibility tags.
     */
    protected ItemStack buildItem(PacketButton button) {
        return button.build(player);
    }

    /**
     * Resolves the NMS ContainerType from the layout row count.
     */
    protected NMSContainerFactory.ContainerType resolveContainerType() {
        int rows = layout.isEmpty() ? 6 : layout.length() / 9;
        switch (rows) {
            case 1: return NMSContainerFactory.ContainerType.GENERIC_9x1;
            case 2: return NMSContainerFactory.ContainerType.GENERIC_9x2;
            case 3: return NMSContainerFactory.ContainerType.GENERIC_9x3;
            case 4: return NMSContainerFactory.ContainerType.GENERIC_9x4;
            case 5: return NMSContainerFactory.ContainerType.GENERIC_9x5;
            case 6: return NMSContainerFactory.ContainerType.GENERIC_9x6;
            default: return NMSContainerFactory.ContainerType.GENERIC_9x6;
        }
    }

    /**
     * Maps raw NMS click button+mode to Bukkit ClickType.
     * <p>
     * NMS mode mapping:
     * 0=PICKUP, 1=QUICK_MOVE, 2=SWAP, 3=CLONE, 4=THROW, 5=QUICK_CRAFT, 6=PICKUP_ALL
     * <p>
     * NMS button mapping for mode 0: 0=LEFT, 1=RIGHT
     * For mode 1: 0=SHIFT_LEFT, 1=SHIFT_RIGHT
     */
    protected ClickType mapClickType(int button, int mode) {
        switch (mode) {
            case 0: // PICKUP
                return button == 0 ? ClickType.LEFT : ClickType.RIGHT;
            case 1: // QUICK_MOVE
                return button == 0 ? ClickType.SHIFT_LEFT : ClickType.SHIFT_RIGHT;
            case 2: // SWAP
                // button 0-8 maps to number keys 1-9
                if (button >= 0 && button <= 8) {
                    return ClickType.NUMBER_KEY;
                }
                return ClickType.UNKNOWN;
            case 3: // CLONE
                return ClickType.MIDDLE;
            case 4: // THROW
                return button == 0 ? ClickType.DROP : ClickType.CONTROL_DROP;
            case 5: // QUICK_CRAFT (drag)
                switch (button) {
                    case 0: return ClickType.LEFT;
                    case 4: return ClickType.RIGHT;
                    case 8: return ClickType.MIDDLE;
                    default: return ClickType.UNKNOWN;
                }
            case 6: // PICKUP_ALL
                return ClickType.WINDOW_BORDER_LEFT;
            default:
                return ClickType.UNKNOWN;
        }
    }

    // === Getters ===

    public Player getPlayer() {
        return player;
    }

    public int getWindowId() {
        return windowId;
    }

    public boolean isOpen() {
        return isOpen;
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
}
