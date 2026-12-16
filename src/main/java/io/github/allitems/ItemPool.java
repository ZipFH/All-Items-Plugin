package io.github.allitems;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.JukeboxPlayable;
import io.papermc.paper.potion.SuspiciousEffectEntry;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.world.flag.FeatureDependant;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.object.ObjectContents;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.MusicInstrument;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.MusicInstrumentMeta;
import org.bukkit.inventory.meta.OminousBottleMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SuspiciousStewMeta;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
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
            "*_spawn_egg", "infested_*",
            // potions of Luck only exist in creative
            "*/luck"
    );

    /** Effects a suspicious stew can have in survival (one per flower). */
    private static final List<String> STEW_EFFECTS = List.of(
            "saturation", "night_vision", "fire_resistance", "blindness", "weakness",
            "regeneration", "jump_boost", "poison", "wither", "nausea"
    );

    /** Ominous bottles drop with amplifier 0 to 4 (Bad Omen I to V). */
    private static final int OMINOUS_LEVELS = 5;
    private static final String[] ROMAN = {"I", "II", "III", "IV", "V"};

    /** Banner patterns whose plain item name is already complete (no ".new" translation). */
    private static final Set<String> FULL_NAME_PATTERNS = Set.of("bordure_indented_banner_pattern", "field_masoned_banner_pattern");

    /** item key -> "atlas sprite", generated from the client jar by tools/generate_sprites.py */
    private static Map<String, String> sprites;

    private ItemPool() {
    }

    public static List<Target> build(FileConfiguration config, World mainWorld, Messages messages) {
        boolean useDefaults = config.getBoolean("items.use-default-exclusions", true);
        List<Pattern> excluded = new ArrayList<>();
        if (useDefaults) {
            DEFAULT_EXCLUDED.forEach(key -> excluded.add(glob(key)));
            DEFAULT_EXCLUDED_PATTERNS.forEach(key -> excluded.add(glob(key)));
        }
        config.getStringList("items.excluded").forEach(key -> excluded.add(glob(key)));
        List<Pattern> forced = config.getStringList("items.forced-include").stream().map(ItemPool::glob).toList();

        // variant groups replace their plain item, so "potion" is not a target when every potion type is
        List<Target> variants = new ArrayList<>();
        Set<Material> replaced = new HashSet<>();
        if (config.getBoolean("items.variants.potions", true)) {
            for (Material bottle : List.of(Material.POTION, Material.SPLASH_POTION, Material.LINGERING_POTION)) {
                addPotions(variants, bottle, mainWorld, messages);
                replaced.add(bottle);
            }
        }
        if (config.getBoolean("items.variants.tipped-arrows", true)) {
            addPotions(variants, Material.TIPPED_ARROW, mainWorld, messages);
            replaced.add(Material.TIPPED_ARROW);
        }
        if (config.getBoolean("items.variants.goat-horns", true)) {
            addGoatHorns(variants);
            replaced.add(Material.GOAT_HORN);
        }
        if (config.getBoolean("items.variants.enchanted-books", true)) {
            addEnchantedBooks(variants);
            replaced.add(Material.ENCHANTED_BOOK);
        }
        if (config.getBoolean("items.variants.suspicious-stews", true)) {
            addStews(variants, mainWorld);
            replaced.add(Material.SUSPICIOUS_STEW);
        }
        if (config.getBoolean("items.variants.ominous-bottles", true)) {
            addOminousBottles(variants);
            replaced.add(Material.OMINOUS_BOTTLE);
        }

        List<Target> pool = new ArrayList<>();
        for (Material material : Material.values()) {
            if (material.isLegacy() || material.isAir() || !material.isItem() || replaced.contains(material)) {
                continue;
            }
            ItemType type = material.asItemType();
            if (type == null || (mainWorld != null && !mainWorld.isEnabled(type))) {
                continue; // needs an experimental datapack that is not enabled
            }
            pool.add(Target.plain(material, plainName(material), sprite(material)));
        }
        for (Target variant : variants) {
            if (!pool.contains(variant)) {
                pool.add(variant);
            }
        }
        pool.removeIf(target -> matches(excluded, target.id()) && !matches(forced, target.id()));
        pool.sort(Comparator.comparing(Target::id));
        return pool;
    }

    // ------------------------------------------------------------------ variant groups

    private static void addPotions(List<Target> out, Material item, World world, Messages messages) {
        String base = item.getKey().getKey();
        for (PotionType type : PotionType.values()) {
            if (!enabled(world, type)) {
                continue;
            }
            String key = type.getKey().getKey();
            String effect = key.replaceFirst("^(strong|long)_", "");
            ItemStack icon = ItemStack.of(item);
            icon.editMeta(PotionMeta.class, meta -> meta.setBasePotionType(type));
            Component name = Component.translatable("item.minecraft." + base + ".effect." + effect);
            if (key.startsWith("strong_")) {
                name = name.append(messages.get("variant-strong"));
            } else if (key.startsWith("long_")) {
                name = name.append(messages.get("variant-long"));
            }
            out.add(Target.variant(base + "/" + key, icon, name,
                    stack -> stack.getItemMeta() instanceof PotionMeta meta && meta.getBasePotionType() == type,
                    sprite(item)));
        }
    }

    private static void addGoatHorns(List<Target> out) {
        for (MusicInstrument instrument : registry(RegistryKey.INSTRUMENT)) {
            ItemStack icon = ItemStack.of(Material.GOAT_HORN);
            icon.editMeta(MusicInstrumentMeta.class, meta -> meta.setInstrument(instrument));
            Component name = Component.translatable(Material.GOAT_HORN.translationKey())
                    .append(Component.text(" (")).append(instrument.description()).append(Component.text(")"));
            out.add(Target.variant("goat_horn/" + id(instrument), icon, name,
                    stack -> stack.getItemMeta() instanceof MusicInstrumentMeta meta && instrument.equals(meta.getInstrument()),
                    sprite(Material.GOAT_HORN)));
        }
    }

    private static void addEnchantedBooks(List<Target> out) {
        for (Enchantment enchantment : registry(RegistryKey.ENCHANTMENT)) {
            ItemStack icon = ItemStack.of(Material.ENCHANTED_BOOK);
            icon.editMeta(EnchantmentStorageMeta.class,
                    meta -> meta.addStoredEnchant(enchantment, enchantment.getMaxLevel(), true));
            Component name = Component.translatable(Material.ENCHANTED_BOOK.translationKey())
                    .append(Component.text(" (")).append(enchantment.description())
                    .append(Component.text(")"));
            // any level of the enchantment counts
            out.add(Target.variant("enchanted_book/" + id(enchantment), icon, name,
                    stack -> stack.getItemMeta() instanceof EnchantmentStorageMeta meta && meta.hasStoredEnchant(enchantment),
                    sprite(Material.ENCHANTED_BOOK)));
        }
    }

    private static void addStews(List<Target> out, World world) {
        Registry<PotionEffectType> effects = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT);
        for (String key : STEW_EFFECTS) {
            PotionEffectType type = effects.get(NamespacedKey.minecraft(key));
            if (type == null || !enabled(world, type)) {
                continue;
            }
            ItemStack icon = ItemStack.of(Material.SUSPICIOUS_STEW);
            icon.editMeta(SuspiciousStewMeta.class, meta -> meta.addCustomEffect(SuspiciousEffectEntry.create(type, 160), true));
            Component name = Component.translatable(Material.SUSPICIOUS_STEW.translationKey())
                    .append(Component.text(" (")).append(Component.translatable(type.translationKey()))
                    .append(Component.text(")"));
            out.add(Target.variant("suspicious_stew/" + key, icon, name,
                    stack -> stack.getItemMeta() instanceof SuspiciousStewMeta meta && meta.hasCustomEffect(type),
                    sprite(Material.SUSPICIOUS_STEW)));
        }
    }

    private static void addOminousBottles(List<Target> out) {
        for (int level = 0; level < OMINOUS_LEVELS; level++) {
            int amplifier = level;
            ItemStack icon = ItemStack.of(Material.OMINOUS_BOTTLE);
            icon.editMeta(OminousBottleMeta.class, meta -> meta.setAmplifier(amplifier));
            Component name = Component.translatable(Material.OMINOUS_BOTTLE.translationKey())
                    .append(Component.text(" " + ROMAN[amplifier]));
            out.add(Target.variant("ominous_bottle/" + (amplifier + 1), icon, name,
                    stack -> stack.getItemMeta() instanceof OminousBottleMeta meta
                            && (meta.hasAmplifier() ? meta.getAmplifier() : 0) == amplifier,
                    sprite(Material.OMINOUS_BOTTLE)));
        }
    }

    // ------------------------------------------------------------------ names and pictures

    /**
     * The item name, completed for items that share one generic name in the game:
     * every music disc is "Music Disc", every armor trim "Smithing Template", most patterns "Banner Pattern".
     */
    static Component plainName(Material material) {
        String key = material.getKey().getKey();
        Component base = Component.translatable(material.translationKey());
        ItemType type = material.asItemType();
        if (type != null && type.hasDefaultData(DataComponentTypes.JUKEBOX_PLAYABLE)) {
            JukeboxPlayable playable = type.getDefaultData(DataComponentTypes.JUKEBOX_PLAYABLE);
            if (playable != null) {
                return withDetail(base, playable.jukeboxSong().getDescription());
            }
        }
        if (key.endsWith("_banner_pattern") && !FULL_NAME_PATTERNS.contains(key)) {
            return Component.translatable(material.translationKey() + ".new"); // "Flower Charge Banner Pattern"
        }
        if (key.endsWith("_armor_trim_smithing_template")) {
            String trim = key.substring(0, key.length() - "_armor_trim_smithing_template".length());
            return withDetail(base, Component.translatable("trim_pattern.minecraft." + trim));
        }
        if (key.endsWith("_upgrade_smithing_template")) {
            String upgrade = key.substring(0, key.length() - "_smithing_template".length());
            return withDetail(base, Component.translatable("upgrade.minecraft." + upgrade));
        }
        return base;
    }

    private static Component withDetail(Component base, Component detail) {
        return base.append(Component.text(" (")).append(detail).append(Component.text(")"));
    }

    /** The item's texture as an inline image (shown by 1.21.9+ clients), or empty if it has none. */
    static Component sprite(Material material) {
        String entry = sprites().get(material.getKey().getKey());
        if (entry == null) {
            return Component.empty();
        }
        String[] parts = entry.split(" ", 2);
        return Component.object(ObjectContents.sprite(Key.key(Key.MINECRAFT_NAMESPACE, parts[0]),
                Key.key(Key.MINECRAFT_NAMESPACE, parts[1])));
    }

    private static synchronized Map<String, String> sprites() {
        if (sprites == null) {
            Properties properties = new Properties();
            try (InputStream in = ItemPool.class.getResourceAsStream("/sprites.properties")) {
                if (in != null) {
                    properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
                }
            } catch (IOException ignored) {
                // no pictures then
            }
            Map<String, String> map = new HashMap<>();
            properties.forEach((k, v) -> map.put(k.toString(), v.toString()));
            sprites = map;
        }
        return sprites;
    }

    private static <T extends Keyed> List<T> registry(RegistryKey<T> key) {
        List<T> out = new ArrayList<>();
        RegistryAccess.registryAccess().getRegistry(key).forEach(out::add);
        out.sort(Comparator.comparing(entry -> entry.getKey().toString()));
        return out;
    }

    /** "sharpness" for vanilla entries, "namespace_key" for datapack ones (kept free of ':' for data.yml). */
    private static String id(Keyed entry) {
        NamespacedKey key = entry.getKey();
        return NamespacedKey.MINECRAFT.equals(key.getNamespace()) ? key.getKey() : key.getNamespace() + "_" + key.getKey();
    }

    private static boolean enabled(World world, FeatureDependant thing) {
        return world == null || world.isEnabled(thing);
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
