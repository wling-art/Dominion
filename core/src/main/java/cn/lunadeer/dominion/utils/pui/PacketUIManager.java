package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.utils.XLogger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Manager for packet-based UI system.
 * <p>
 * Handles windowId allocation (128-255 cyclic per player), view lifecycle
 * registration, and cleanup on player disconnect.
 * <p>
 * Replaces {@link cn.lunadeer.dominion.utils.scui.ChestUserInterfaceManager}
 * for packet-based views.
 * <p>
 * Initialize in {@code Dominion.onEnable()}:
 * <pre>{@code
 * new PacketUIManager(this);
 * }</pre>
 */
public class PacketUIManager implements Listener {

    private static PacketUIManager instance;

    private final Map<UUID, PacketChestView> openViews = new HashMap<>();
    private final Map<UUID, Integer> windowIdCounters = new HashMap<>();

    /**
     * Gets the singleton instance.
     *
     * @return the PacketUIManager instance
     * @throws IllegalStateException if not yet initialized
     */
    public static PacketUIManager getInstance() {
        if (instance == null) {
            throw new IllegalStateException("PacketUIManager has not been initialized. Call new PacketUIManager(plugin) first.");
        }
        return instance;
    }

    /**
     * Creates and initializes the PacketUIManager.
     * Registers Bukkit event listeners for player quit and inventory close.
     *
     * @param plugin the JavaPlugin instance
     */
    public PacketUIManager(JavaPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        instance = this;
        XLogger.debug("PacketUIManager initialized");
    }

    /**
     * Allocates a window ID for a player in the range 128-255 (cyclic).
     * <p>
     * Window IDs >= 128 are used for packet UIs to avoid conflicts with
     * real server-side container window IDs (which are typically < 128).
     *
     * @param player the player to allocate a window ID for
     * @return the allocated window ID (128-255)
     */
    public int allocateWindowId(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        int id = windowIdCounters.getOrDefault(uuid, 127);
        id = (id >= 255) ? 128 : id + 1;
        windowIdCounters.put(uuid, id);
        return id;
    }

    /**
     * Gets or creates a PacketChestView for a player.
     * <p>
     * If the player already has an open view, it is closed and a new one is created.
     * This mirrors the behavior of {@link cn.lunadeer.dominion.utils.scui.ChestUserInterfaceManager#getViewOf(Player)}.
     *
     * @param player the player
     * @return a new PacketChestView
     */
    @NotNull
    public PacketChestView getView(@NotNull Player player) {
        PacketChestView existing = openViews.get(player.getUniqueId());
        if (existing != null) {
            existing.close();
        }
        return new PacketChestView(player, allocateWindowId(player));
    }

    /**
     * Creates a new PacketChestListView for a player.
     *
     * @param player the player
     * @return a new PacketChestListView
     */
    @NotNull
    public PacketChestListView getListView(@NotNull Player player) {
        return new PacketChestListView(player, allocateWindowId(player));
    }

    /**
     * Registers an open view for a player.
     *
     * @param view the view to register
     */
    public void register(@NotNull PacketChestView view) {
        openViews.put(view.getPlayer().getUniqueId(), view);
    }

    /**
     * Unregisters a view for a player.
     *
     * @param player the player whose view to unregister
     */
    public void unregister(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        if (openViews.containsKey(uuid)) {
            XLogger.debug("Unregistering PacketChestView for player: {0}", player.getName());
            openViews.remove(uuid);
        }
    }

    /**
     * Gets the currently open view for a player, if any.
     *
     * @param player the player
     * @return the open view, or null if none
     */
    public PacketChestView getOpenView(@NotNull Player player) {
        return openViews.get(player.getUniqueId());
    }

    /**
     * Cleans up when a player quits the server.
     */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        PacketChestView view = openViews.get(player.getUniqueId());
        if (view != null) {
            XLogger.debug("Cleaning up PacketChestView for quitting player: {0}", player.getName());
            view.close();
        }
        windowIdCounters.remove(player.getUniqueId());
    }

    /**
     * Handles Bukkit's InventoryCloseEvent.
     * <p>
     * If a player has an open packet view and closes their inventory via ESC,
     * this ensures the view state is cleaned up and the close packet is sent
     * to properly terminate the client-side container.
     */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        PacketChestView view = openViews.get(player.getUniqueId());
        if (view != null && view.isOpen()) {
            // Player closed via ESC — clean up the packet view
            XLogger.debug("Player {0} closed inventory with open PacketChestView, cleaning up", player.getName());
            view.close();
        }
    }
}
