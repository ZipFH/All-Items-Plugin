package io.github.allitems;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Loads lang/<language>.yml and renders MiniMessage strings, falling back to the bundled English file. */
public final class Messages {

    private static final String[] BUNDLED = {"en", "de"};

    private final JavaPlugin plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private YamlConfiguration lang = new YamlConfiguration();
    private YamlConfiguration fallback = new YamlConfiguration();

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load(String language) {
        for (String code : BUNDLED) {
            File file = new File(plugin.getDataFolder(), "lang/" + code + ".yml");
            if (!file.exists()) {
                plugin.saveResource("lang/" + code + ".yml", false);
            }
        }
        fallback = loadBundled("en");

        File file = new File(plugin.getDataFolder(), "lang/" + language + ".yml");
        if (file.exists()) {
            lang = YamlConfiguration.loadConfiguration(file);
        } else {
            plugin.getLogger().warning("Language file lang/" + language + ".yml not found, using English.");
            lang = fallback;
        }
    }

    private YamlConfiguration loadBundled(String code) {
        try (InputStream in = plugin.getResource("lang/" + code + ".yml")) {
            if (in == null) {
                return new YamlConfiguration();
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new YamlConfiguration();
        }
    }

    public String raw(String key) {
        String value = lang.getString(key);
        if (value == null) {
            value = fallback.getString(key, key);
        }
        return value;
    }

    public Component get(String key, TagResolver... resolvers) {
        return miniMessage.deserialize(raw(key), resolvers);
    }

    public Component prefixed(String key, TagResolver... resolvers) {
        return get("prefix").append(get(key, resolvers));
    }

    public void send(Audience audience, String key, TagResolver... resolvers) {
        audience.sendMessage(prefixed(key, resolvers));
    }

    public List<Component> list(String key, TagResolver... resolvers) {
        List<String> lines = lang.getStringList(key);
        if (lines.isEmpty()) {
            lines = fallback.getStringList(key);
        }
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(miniMessage.deserialize(line, resolvers));
        }
        return out;
    }
}
