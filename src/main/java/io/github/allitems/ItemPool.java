package io.github.allitems;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Builds the list of items that count for the challenge.
 *
 * <p>The list is read from the server's own item registry at startup, so new items in 26.3 (and later
 * updates) are picked up automatically. Items that need a disabled experimental feature in the main
 * world are left out, as are items that cannot be obtained in survival.
 */
public final class ItemPool {

    /** Items that cannot be obtained in survival (exact item keys). */
    private static final Set<String> DEFAULT_EXCLUDED = Set.of(
            "bedrock", "barrier", "light", "structure_void", "structure_block", "jigsaw",
            "command_block", "chain_command_block", "repeating_command_block", "command_block_minecart",
            "debug_stick", "knowledge_book", "test_block", "test_instance_block",
            "spawner", "trial_spawner", "vault",
            "budding_amethyst", "reinforced_deepslate", "end_portal_frame", "petrified_oak_slab",
            "player_head", "farmland", "dirt_path", "chorus_plant", "frogspawn",
            "suspicious_sand", "suspicious_gravel"
    );

    /** Patterns for whole families of unobtainable items. */
    private static final List<String> DEFAULT_EXCLUDED_PATTERNS = List.of(
            "*_spawn_egg", "infested_*"
    );

    private ItemPool() {
    }

    public static List<Material> build(FileConfiguration config, World mainWorld) {
        boolean useDefaults = config.getBoolean("items.use-default-exclusions", true);
        List<Pattern> excluded = new ArrayList<>();
        if (useDefaults) {
            DEFAULT_EXCLUDED.forEach(key -> excluded.add(glob(key)));
            DEFAULT_EXCLUDED_PATTERNS.forEach(key -> excluded.add(glob(key)));
        }
        config.getStringList("items.excluded").forEach(key -> excluded.add(glob(key)));
        List<Pattern> forced = config.getStringList("items.forced-include").stream().map(ItemPool::glob).toList();

        List<Material> pool = new ArrayList<>();
        for (Material material : Material.values()) {
            if (material.isLegacy() || material.isAir() || !material.isItem()) {
                continue;
            }
            ItemType type = material.asItemType();
            if (type == null || (mainWorld != null && !mainWorld.isEnabled(type))) {
                continue; // needs an experimental datapack that is not enabled
            }
            String key = material.getKey().getKey();
            if (matches(excluded, key) && !matches(forced, key)) {
                continue;
            }
            pool.add(material);
        }
        pool.sort(Comparator.comparing(m -> m.getKey().toString()));
        return pool;
    }

    private static boolean matches(List<Pattern> patterns, String key) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(key).matches()) {
                return true;
            }
        }
        return false;
    }

    /** Turns "minecraft:*_banner_pattern" or "*_banner_pattern" into a regex on the item key. */
    private static Pattern glob(String raw) {
        String key = raw.trim().toLowerCase(Locale.ROOT);
        if (key.startsWith("minecraft:")) {
            key = key.substring("minecraft:".length());
        }
        StringBuilder regex = new StringBuilder();
        for (String part : key.split("\\*", -1)) {
            if (!regex.isEmpty()) {
                regex.append(".*");
            }
            regex.append(Pattern.quote(part));
        }
        return Pattern.compile(regex.toString());
    }
}
