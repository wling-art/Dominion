package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.utils.XLogger;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manager for packet-based UI system.
 * <p>
 * Handles view lifecycle registration and cleanup on player disconnect.
 * Uses Bukkit's real container API (via {@link PacketChestViewHolder}) so no
 * windowId management or Netty handlers are needed.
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

    private final Map<UUID, PacketChestView> openViews = new ConcurrentHashMap<>();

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
     * Registers Bukkit event listeners for player quit and the PacketUI event listener
     * for inventory click/close handling.
     *
     * @param plugin the JavaPlugin instance
     */
    public PacketUIManager(JavaPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getPluginManager().registerEvents(new PacketUIEventListener(), plugin);
        instance = this;
        XLogger.debug("PacketUIManager initialized");
    }

    /**
     * Gets or creates a PacketChestView for a player.
     * <p>
     * If the player already has an open view, it is closed and a new one is created.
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
        return new PacketChestView(player);
    }

    /**
     * Creates a new PacketChestListView for a player.
     *
     * @param player the player
     * @return a new PacketChestListView
     */
    @NotNull
    public PacketChestListView getListView(@NotNull Player player) {
        return new PacketChestListView(player);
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
            view.setOpen(false);
            openViews.remove(player.getUniqueId());
        }
    }

}
