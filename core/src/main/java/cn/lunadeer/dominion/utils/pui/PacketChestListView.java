package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.utils.scui.configuration.ButtonConfiguration;
import cn.lunadeer.dominion.utils.scui.configuration.ListViewConfiguration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Packet-based chest list view with pagination support.
 * <p>
 * Extends {@link PacketChestView} with list pagination capabilities.
 * Uses NMS packets for zero-flash page transitions — only ContainerSetContentPacket
 * is sent when changing pages (no OpenScreenPacket re-send).
 * <p>
 * Replaces {@link cn.lunadeer.dominion.utils.scui.ChestListView}.
 */
public class PacketChestListView extends PacketChestView {

    private final List<PacketButton> items = new ArrayList<>();
    private int currentPage = 1;
    private int pageSize;
    private char itemSymbol;
    private boolean layoutSet = false;
    private ListViewConfiguration configCopy;

    public PacketChestListView(@NotNull Player player, int windowId) {
        super(player, windowId);
    }

    /**
     * Applies a list view configuration and sets the current page.
     * <p>
     * Validates that the layout contains the required symbols (item, preview, next).
     * Calculates page size from the number of item symbol positions in the layout.
     *
     * @param config      the list view configuration
     * @param currentPage the page number to display (1-based)
     * @return this view for method chaining
     */
    public PacketChestListView applyListConfiguration(@NotNull ListViewConfiguration config, int currentPage) {
        this.configCopy = config;
        if (currentPage < 1) {
            throw new IllegalArgumentException("Page number must be greater than 0.");
        }
        this.currentPage = currentPage;
        super.setLayout(config.layout);
        this.itemSymbol = config.itemSymbol.charAt(0);

        if (!this.getLayout().contains(String.valueOf(itemSymbol))) {
            throw new IllegalArgumentException("Layout must contain the item symbol: " + itemSymbol);
        }
        if (config.previewButton != null && !this.getLayout().contains(String.valueOf(config.previewButton.getSymbol()))) {
            throw new IllegalArgumentException("Layout must contain the preview button symbol: " + config.previewButton.getSymbol());
        }
        if (config.nextButton != null && !this.getLayout().contains(String.valueOf(config.nextButton.getSymbol()))) {
            throw new IllegalArgumentException("Layout must contain the next button symbol: " + config.nextButton.getSymbol());
        }

        this.pageSize = (int) this.getLayout().chars().filter(ch -> ch == itemSymbol).count();
        this.layoutSet = true;
        return this;
    }

    /**
     * Adds a list item to the view.
     *
     * @param item the button to add as a list item
     * @return this view for method chaining
     */
    public PacketChestListView addItem(@NotNull PacketButton item) {
        items.add(item);
        return this;
    }

    /**
     * Clears item buttons from the current layout positions.
     */
    public void clearCurrentItemButtons() {
        String currentLayout = this.getLayout();
        for (int i = 0; i < currentLayout.length(); i++) {
            if (currentLayout.charAt(i) == itemSymbol) {
                this.removeButton(i);
            }
        }
    }

    /**
     * Opens the list view with pagination.
     * <p>
     * On first call, sends OpenScreenPacket + ContainerSetContentPacket.
     * On page change (via prev/next buttons), only sends ContainerSetContentPacket
     * for zero-flash refresh.
     */
    @Override
    public void open() {
        if (!layoutSet) {
            throw new IllegalStateException("List layout must be set before opening the view.");
        }

        this.clearCurrentItemButtons();

        // Fill item positions for the current page
        int itemSymbolPosition = -1;
        int startIndex = (currentPage - 1) * pageSize;
        int endIndex = Math.min(currentPage * pageSize, items.size());

        for (int idx = startIndex; idx < endIndex; idx++) {
            itemSymbolPosition = this.getLayout().indexOf(itemSymbol, itemSymbolPosition + 1);
            if (itemSymbolPosition < 0 || itemSymbolPosition >= this.getLayout().length()) {
                break; // No more layout positions for items
            }
            this.setButton(itemSymbolPosition, items.get(idx));
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) items.size() / pageSize));

        // Set Preview (Previous) Button
        if (configCopy.previewButton != null) {
            this.setButton(configCopy.previewButton.getSymbol(),
                    PacketButton.of(configCopy.previewButton, type -> {
                        if (currentPage <= 1) return;
                        applyListConfiguration(configCopy, currentPage - 1);
                        refreshPage();
                    }).setLoreArgs(currentPage, totalPages));
        }

        // Set Next Button
        if (configCopy.nextButton != null) {
            this.setButton(configCopy.nextButton.getSymbol(),
                    PacketButton.of(configCopy.nextButton, type -> {
                        if (currentPage * pageSize >= items.size()) return;
                        applyListConfiguration(configCopy, currentPage + 1);
                        refreshPage();
                    }).setLoreArgs(currentPage, totalPages));
        }

        // If view is already open, use refresh (zero-flash); otherwise open normally
        if (isOpen()) {
            refresh();
        } else {
            super.open();
        }
    }

    /**
     * Refreshes the page content with zero-flash.
     * Re-fills items and pagination buttons, then sends only ContainerSetContentPacket.
     */
    private void refreshPage() {
        this.clearCurrentItemButtons();

        // Re-fill item positions for the new page
        int itemSymbolPosition = -1;
        int startIndex = (currentPage - 1) * pageSize;
        int endIndex = Math.min(currentPage * pageSize, items.size());

        for (int idx = startIndex; idx < endIndex; idx++) {
            itemSymbolPosition = this.getLayout().indexOf(itemSymbol, itemSymbolPosition + 1);
            if (itemSymbolPosition < 0 || itemSymbolPosition >= this.getLayout().length()) {
                break;
            }
            this.setButton(itemSymbolPosition, items.get(idx));
        }

        int totalPages = Math.max(1, (int) Math.ceil((double) items.size() / pageSize));

        // Update pagination buttons
        if (configCopy.previewButton != null) {
            this.setButton(configCopy.previewButton.getSymbol(),
                    PacketButton.of(configCopy.previewButton, type -> {
                        if (currentPage <= 1) return;
                        applyListConfiguration(configCopy, currentPage - 1);
                        refreshPage();
                    }).setLoreArgs(currentPage, totalPages));
        }

        if (configCopy.nextButton != null) {
            this.setButton(configCopy.nextButton.getSymbol(),
                    PacketButton.of(configCopy.nextButton, type -> {
                        if (currentPage * pageSize >= items.size()) return;
                        applyListConfiguration(configCopy, currentPage + 1);
                        refreshPage();
                    }).setLoreArgs(currentPage, totalPages));
        }

        // Send only the content packet (zero-flash)
        refresh();
    }

    // === Getters ===

    public int getCurrentPage() {
        return currentPage;
    }

    public int getPageSize() {
        return pageSize;
    }

    public List<PacketButton> getItems() {
        return items;
    }
}
