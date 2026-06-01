package cn.lunadeer.dominion.utils.pui;

import cn.lunadeer.dominion.api.dtos.PlayerDTO;
import cn.lunadeer.dominion.cache.CacheManager;
import cn.lunadeer.dominion.utils.ColorParser;
import cn.lunadeer.dominion.utils.LegacyToMiniMessage;
import cn.lunadeer.dominion.utils.Misc;
import cn.lunadeer.dominion.utils.XLogger;
import cn.lunadeer.dominion.utils.scheduler.Scheduler;
import cn.lunadeer.dominion.utils.scui.configuration.ButtonConfiguration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;

import java.net.URL;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static cn.lunadeer.dominion.managers.HooksManager.setPlaceholder;
import static cn.lunadeer.dominion.utils.Misc.formatString;
import static cn.lunadeer.dominion.utils.Misc.formatStringList;

/**
 * Packet-based button for packet UI system.
 * <p>
 * Replaces {@link cn.lunadeer.dominion.utils.scui.ChestButton} with support for
 * NMS packet-based rendering (no server-side inventory).
 * <p>
 * Use {@link #of(ButtonConfiguration, ClickHandler)} factory method to create
 * buttons without anonymous inner classes.
 */
public abstract class PacketButton {

    /**
     * Functional interface for click handling.
     * Eliminates the need for anonymous inner classes.
     */
    @FunctionalInterface
    public interface ClickHandler {
        void onClick(ClickType type);
    }

    private final char symbol;
    private String displayName;
    private List<String> lore;
    private volatile ItemStack item;

    /**
     * Constructs a PacketButton from a ButtonConfiguration.
     * Handles PLAYER_HEAD with B64/URL/NAME textures asynchronously.
     *
     * @param config the button configuration
     */
    public PacketButton(ButtonConfiguration config) {
        if (config.material.contains(";")) {
            String[] parts = config.material.split(";");
            if (parts.length == 3 && parts[0].equalsIgnoreCase("PLAYER_HEAD")) {
                // Handle PLAYER_HEAD with B64 or URL
                this.item = new ItemStack(Material.PLAYER_HEAD);
                Scheduler.runTaskAsync(() -> {
                    try {
                        ItemStack skullItem = new ItemStack(Material.PLAYER_HEAD);
                        SkullMeta meta = (SkullMeta) skullItem.getItemMeta();
                        PlayerProfile profile = Bukkit.createPlayerProfile(UUID.randomUUID(), null);
                        PlayerTextures textures = profile.getTextures();
                        if (parts[1].equalsIgnoreCase("B64")) {
                            String textureDecoded = new String(Base64.getDecoder().decode(parts[2]));
                            JSONObject json = (JSONObject) new JSONParser().parse(textureDecoded);
                            String skinUrlString = (String) ((JSONObject) ((JSONObject) json.get("textures")).get("SKIN")).get("url");
                            textures.setSkin(new URL(skinUrlString));
                        } else if (parts[1].equalsIgnoreCase("URL")) {
                            String skinUrlString = parts[2];
                            textures.setSkin(new URL(skinUrlString));
                        } else if (parts[1].equalsIgnoreCase("NAME")) {
                            PlayerDTO cachedPlayer = CacheManager.instance.getPlayer(parts[2]);
                            if (cachedPlayer == null) {
                                URL url = new URL("http://textures.minecraft.net/texture/613ba1403f98221fab6f4ae0f9e5298068262258966e8f9e53cdedd97aa45ef1");
                                textures.setSkin(url);
                            } else {
                                textures.setSkin(cachedPlayer.getSkinUrl());
                            }
                        } else {
                            throw new IllegalArgumentException("Invalid PLAYER_HEAD texture type: " + parts[1] +
                                    ". Expected 'B64' or 'URL' or 'NAME'.");
                        }
                        profile.setTextures(textures);
                        meta.setOwnerProfile(profile);
                        skullItem.setItemMeta(meta);
                        this.item = skullItem; // volatile atomic swap
                    } catch (Exception e) {
                        XLogger.debug("Failed to parse texture data: {0} {1}", parts[2], e.getMessage());
                    }
                });
            } else {
                throw new IllegalArgumentException("Invalid material type: " + config.material);
            }
        } else {
            this.item = new ItemStack(Material.valueOf(config.material));
        }
        this.symbol = config.getSymbol();
        this.displayName = config.name;
        this.lore = new ArrayList<>(config.lore);
    }

    /**
     * Factory method to create a PacketButton without anonymous inner classes.
     * <p>
     * Instead of:
     * <pre>{@code
     * new PacketButton(config) {
     *     @Override
     *     public void onClick(ClickType type) { ... }
     * };
     * }</pre>
     * Use:
     * <pre>{@code
     * PacketButton.of(config, type -> { ... });
     * }</pre>
     *
     * @param config  the button configuration
     * @param handler the click handler
     * @return a new PacketButton instance
     */
    public static PacketButton of(ButtonConfiguration config, ClickHandler handler) {
        return new PacketButton(config) {
            @Override
            public void onClick(ClickType type) {
                handler.onClick(type);
            }
        };
    }

    /**
     * Called when the button is clicked.
     *
     * @param type the click type
     */
    public abstract void onClick(ClickType type);

    /**
     * Sets the display name of the button with formatted arguments.
     *
     * @param args The arguments to format the display name.
     * @return This PacketButton for method chaining.
     */
    public PacketButton setDisplayNameArgs(Object... args) {
        this.displayName = formatString(displayName, args);
        return this;
    }

    /**
     * Sets the lore of the button with formatted arguments.
     *
     * @param args The arguments to format the lore.
     * @return This PacketButton for method chaining.
     */
    public PacketButton setLoreArgs(Object... args) {
        this.lore = formatStringList(lore, args);
        return this;
    }

    /**
     * Builds the ItemStack for this button, applying PlaceholderAPI, ColorParser,
     * and LegacyToMiniMessage processing.
     *
     * @param viewOwner the player who will see this button (for placeholder resolution)
     * @return the built ItemStack
     */
    public ItemStack build(Player viewOwner) {
        // Create a copy so we don't mutate the original
        ItemStack result = item.clone();
        ItemMeta meta = result.getItemMeta();
        if (displayName != null) {
            String name = setPlaceholder(viewOwner, displayName);
            name = ColorParser.getBukkitType(name);
            if (Misc.isPaper()) {
                meta.displayName(LegacyToMiniMessage.parse(name).decoration(TextDecoration.ITALIC, false));
            } else {
                meta.setDisplayName(name);
            }
        }
        if (lore != null) {
            List<Component> componentsLore = new ArrayList<>();
            List<String> processedLore = new ArrayList<>(lore);
            for (int i = 0; i < processedLore.size(); i++) {
                processedLore.set(i, setPlaceholder(viewOwner, processedLore.get(i)));
                processedLore.set(i, ColorParser.getBukkitType(processedLore.get(i)));
                componentsLore.add(LegacyToMiniMessage.parse(processedLore.get(i)).decoration(TextDecoration.ITALIC, false));
            }
            if (Misc.isPaper()) {
                meta.lore(componentsLore);
            } else {
                meta.setLore(processedLore);
            }
        }
        result.setItemMeta(meta);
        return result;
    }

    /**
     * Gets the symbol character for this button.
     *
     * @return the symbol character
     */
    public char getSymbol() {
        return symbol;
    }
}
