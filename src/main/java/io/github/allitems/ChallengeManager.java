package io.github.allitems;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/** Holds the challenge state and runs the timer, inventory checks and HUD. */
public final class ChallengeManager {

    public enum Mode {
        SHARED, INDIVIDUAL;

        public static Mode parse(String raw) {
            if (raw == null) {
                return null;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "shared", "team", "global" -> SHARED;
                case "individual", "solo", "player", "personal" -> INDIVIDUAL;
                default -> null;
            };
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Status { NOT_STARTED, RUNNING, PAUSED, COMPLETE }

    private static final int MAX_COLLECTS_PER_CHECK = 64;

    private final AllItemsPlugin plugin;
    private final Messages messages;
    private final File dataFile;

    private List<Target> pool = List.of();
    private Map<String, Target> byId = Map.of();
    private Mode mode = Mode.SHARED;
    private long seed;
    private boolean started;
    private boolean running;
    private long elapsedMs;
    private long lastTickNanos;
    private boolean dirty;

    private Progress shared;
    private final Map<UUID, Progress> individual = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    private final Map<UUID, BossBar> bars = new HashMap<>();

    public ChallengeManager(AllItemsPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
        this.dataFile = new File(plugin.getDataFolder(), "data.yml");
    }

    // ------------------------------------------------------------------ setup

    public void rebuildPool() {
        World main = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
        pool = ItemPool.build(plugin.getConfig(), main, messages);
        Map<String, Target> ids = new HashMap<>();
        pool.forEach(t -> ids.put(t.id(), t));
        byId = ids;
        if (shared != null) {
            shared.normalize(pool, seed);
        }
        individual.values().forEach(p -> p.normalize(pool, seed));
        dirty = true;
    }

    public int poolSize() {
        return pool.size();
    }

    public void applyConfig() {
        Mode configured = Mode.parse(plugin.getConfig().getString("mode", "shared"));
        if (configured == null) {
            plugin.getLogger().warning("Unknown mode in config.yml, using shared.");
            configured = Mode.SHARED;
        }
        if (configured != mode) {
            if (started) {
                plugin.getLogger().info("Mode in config.yml changed to " + configured.id() + ", resetting progress.");
            }
            mode = configured;
            if (started) {
                resetState(ThreadLocalRandom.current().nextLong());
            }
        }
        hideAllBars();
    }

    // ------------------------------------------------------------------ state queries

    public Mode mode() {
        return mode;
    }

    public long seed() {
        return seed;
    }

    public long elapsedMs() {
        return elapsedMs;
    }

    public Status status() {
        if (!started) {
            return Status.NOT_STARTED;
        }
        if (mode == Mode.SHARED && shared != null && shared.isComplete()) {
            return Status.COMPLETE;
        }
        return running ? Status.RUNNING : Status.PAUSED;
    }

    public boolean isStarted() {
        return started;
    }

    /** The progress a player sees: the shared queue, or their own in individual mode. */
    public Progress progressFor(Player player) {
        if (mode == Mode.SHARED) {
            return shared;
        }
        names.put(player.getUniqueId(), player.getName());
        return individual.computeIfAbsent(player.getUniqueId(), id -> {
            dirty = true;
            return Progress.create(pool, seed);
        });
    }

    public Progress progressByName(String name) {
        if (mode == Mode.SHARED) {
            return shared;
        }
        Player online = Bukkit.getPlayerExact(name);
        if (online != null && started) {
            return progressFor(online);
        }
        for (Map.Entry<UUID, String> e : names.entrySet()) {
            if (e.getValue().equalsIgnoreCase(name)) {
                return individual.get(e.getKey());
            }
        }
        return null;
    }

    public Collection<String> knownPlayerNames() {
        return names.values();
    }

    // ------------------------------------------------------------------ commands

    public void start(Audience sender) {
        if (started && running) {
            messages.send(sender, "already-running");
            return;
        }
        if (started) {
            resume(sender);
            return;
        }
        if (shared == null) {
            shared = Progress.create(pool, seed);
        }
        started = true;
        running = true;
        lastTickNanos = 0;
        dirty = true;
        broadcast("started", Placeholder.unparsed("mode", mode.id()),
                Placeholder.unparsed("total", String.valueOf(pool.size())),
                Placeholder.unparsed("seed", String.valueOf(seed)));
        if (mode == Mode.SHARED && shared.current() != null) {
            broadcast("next-target", item(shared.current()));
        } else if (mode == Mode.INDIVIDUAL) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                Target target = progressFor(player).current();
                if (target != null) {
                    messages.send(player, "next-target", item(target));
                }
            }
        }
        check();
    }

    public void pause(Audience sender) {
        if (!started || !running) {
            messages.send(sender, "not-running");
            return;
        }
        running = false;
        dirty = true;
        broadcast("paused");
    }

    public void resume(Audience sender) {
        if (!started) {
            messages.send(sender, "not-started");
            return;
        }
        if (running) {
            messages.send(sender, "already-running");
            return;
        }
        if (status() == Status.COMPLETE) {
            messages.send(sender, "already-complete");
            return;
        }
        running = true;
        lastTickNanos = 0;
        dirty = true;
        broadcast("resumed");
    }

    public void reset(Long newSeed) {
        long value = newSeed != null ? newSeed : ThreadLocalRandom.current().nextLong();
        resetState(value);
        broadcast("reset", Placeholder.unparsed("seed", String.valueOf(value)));
    }

    public void setMode(Mode newMode) {
        mode = newMode;
        plugin.getConfig().set("mode", newMode.id());
        plugin.saveConfig();
        resetState(ThreadLocalRandom.current().nextLong());
        broadcast("mode-changed", Placeholder.unparsed("mode", newMode.id()));
    }

    private void resetState(long newSeed) {
        seed = newSeed;
        started = false;
        running = false;
        elapsedMs = 0;
        lastTickNanos = 0;
        shared = Progress.create(pool, seed);
        individual.clear();
        hideAllBars();
        dirty = true;
        save();
    }

    /** Skips the current item of the given progress. Returns false if there was nothing to skip. */
    public boolean skip(Progress progress, Player owner) {
        if (progress == null || progress.isComplete()) {
            return false;
        }
        Target skippedItem = progress.current();
        progress.skip(elapsedMs);
        dirty = true;
        Audience audience = audienceFor(owner);
        messages.send(audience, "skipped", item(skippedItem));
        playSound(audience, "sounds.skip");
        afterAdvance(progress, owner);
        return true;
    }

    // ------------------------------------------------------------------ ticking

    public void tick() {
        long now = System.nanoTime();
        boolean timerActive = isTimerActive();
        if (timerActive && lastTickNanos != 0) {
            elapsedMs += (now - lastTickNanos) / 1_000_000L;
        }
        lastTickNanos = now;

        if (started && running) {
            check();
        }
        updateHud(timerActive);
    }

    private boolean isTimerActive() {
        if (!started || !running || status() == Status.COMPLETE) {
            return false;
        }
        return !(plugin.getConfig().getBoolean("timer.pause-when-empty", true) && Bukkit.getOnlinePlayers().isEmpty());
    }

    /** Checks all online inventories for current targets. */
    public void check() {
        if (!started || !running) {
            return;
        }
        if (mode == Mode.SHARED) {
            for (int i = 0; i < MAX_COLLECTS_PER_CHECK && !shared.isComplete(); i++) {
                Target target = shared.current();
                Player finder = null;
                int slot = -1;
                for (Player player : Bukkit.getOnlinePlayers()) {
                    slot = findSlot(player, target);
                    if (slot >= 0) {
                        finder = player;
                        break;
                    }
                }
                if (finder == null) {
                    break;
                }
                collect(shared, finder, target, slot);
            }
        } else {
            for (Player player : Bukkit.getOnlinePlayers()) {
                Progress progress = progressFor(player);
                for (int i = 0; i < MAX_COLLECTS_PER_CHECK && !progress.isComplete(); i++) {
                    Target target = progress.current();
                    int slot = findSlot(player, target);
                    if (slot < 0) {
                        break;
                    }
                    collect(progress, player, target, slot);
                }
            }
        }
    }

    /** The inventory slot (including armor and offhand) holding a stack that counts for the target, or -1. */
    private static int findSlot(Player player, Target target) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (target.matches(contents[i])) {
                return i;
            }
        }
        return -1;
    }

    private void collect(Progress progress, Player player, Target material, int slot) {
        if (plugin.getConfig().getBoolean("consume-item", false)) {
            PlayerInventory inventory = player.getInventory();
            ItemStack stack = inventory.getItem(slot);
            if (stack != null) {
                stack.setAmount(stack.getAmount() - 1);
                inventory.setItem(slot, stack.getAmount() > 0 ? stack : null);
            }
        }
        progress.collect(material, player.getName(), elapsedMs);
        dirty = true;

        TagResolver[] tags = {
                Placeholder.unparsed("player", player.getName()),
                item(material),
                Placeholder.unparsed("done", String.valueOf(progress.finishedCount())),
                Placeholder.unparsed("total", String.valueOf(progress.total()))
        };
        if (mode == Mode.SHARED) {
            broadcast("collected-shared", tags);
            playSound(Bukkit.getServer(), "sounds.collect");
        } else {
            if (plugin.getConfig().getBoolean("broadcast-individual", true)) {
                broadcast("collected-individual", tags);
            } else {
                messages.send(player, "collected-individual", tags);
            }
            playSound(player, "sounds.collect");
        }
        afterAdvance(progress, mode == Mode.SHARED ? null : player);
    }

    private void afterAdvance(Progress progress, Player owner) {
        Audience audience = audienceFor(owner);
        if (progress.isComplete()) {
            Component time = Component.text(formatTime(elapsedMs));
            if (mode == Mode.SHARED) {
                running = false;
                broadcast("completed", Placeholder.component("time", time));
            } else {
                broadcast("completed-player", Placeholder.unparsed("player", owner != null ? owner.getName() : "?"),
                        Placeholder.component("time", time));
            }
            audience.showTitle(Title.title(messages.get("completed-title"),
                    messages.get("completed-subtitle", Placeholder.component("time", time))));
            playSound(audience, "sounds.complete");
            save();
        } else {
            messages.send(audience, "next-target", item(progress.current()));
        }
    }

    // ------------------------------------------------------------------ HUD

    private void updateHud(boolean timerActive) {
        FileConfiguration config = plugin.getConfig();
        boolean barsEnabled = config.getBoolean("bossbar.enabled", true);
        boolean actionBar = config.getBoolean("timer.action-bar", true);
        Set<UUID> online = new HashSet<>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());
            if (!started) {
                continue;
            }
            Progress progress = progressFor(player);
            if (barsEnabled) {
                BossBar bar = bars.computeIfAbsent(player.getUniqueId(), id -> {
                    BossBar created = BossBar.bossBar(Component.empty(), 0f, barColor(), barOverlay());
                    player.showBossBar(created);
                    return created;
                });
                renderBar(bar, progress);
            }
            if (actionBar) {
                String key = status() == Status.RUNNING && timerActive || status() == Status.COMPLETE
                        ? "actionbar" : "actionbar-paused";
                player.sendActionBar(messages.get(key, Placeholder.unparsed("time", formatTime(elapsedMs))));
            }
        }

        if (!started || !barsEnabled) {
            hideAllBars();
        } else {
            bars.keySet().removeIf(id -> !online.contains(id));
        }
    }

    private void renderBar(BossBar bar, Progress progress) {
        if (progress.isComplete()) {
            long time = progress.completedAtMs() >= 0 ? progress.completedAtMs() : elapsedMs;
            bar.name(messages.get("bossbar-done", Placeholder.unparsed("time", formatTime(time))));
            bar.progress(1f);
            return;
        }
        int total = Math.max(1, progress.total());
        float fraction = Math.max(0f, Math.min(1f, progress.finishedCount() / (float) total));
        String key = running ? "bossbar" : "bossbar-paused";
        Component name = messages.get(key,
                itemPlain(progress.current()),
                Placeholder.unparsed("done", String.valueOf(progress.finishedCount())),
                Placeholder.unparsed("total", String.valueOf(progress.total())),
                Placeholder.unparsed("percent", percent(progress)));
        Component sprite = progress.current().sprite();
        if (plugin.getConfig().getBoolean("bossbar.icon", true) && !sprite.equals(Component.empty())) {
            name = sprite.append(Component.space()).append(name);
        }
        bar.name(name);
        bar.progress(fraction);
    }

    public void hideAllBars() {
        for (Map.Entry<UUID, BossBar> e : bars.entrySet()) {
            Player player = Bukkit.getPlayer(e.getKey());
            if (player != null) {
                player.hideBossBar(e.getValue());
            }
        }
        bars.clear();
    }

    public void forgetBar(UUID playerId) {
        bars.remove(playerId);
    }

    private BossBar.Color barColor() {
        try {
            return BossBar.Color.valueOf(plugin.getConfig().getString("bossbar.color", "GREEN").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return BossBar.Color.GREEN;
        }
    }

    private BossBar.Overlay barOverlay() {
        try {
            return BossBar.Overlay.valueOf(plugin.getConfig().getString("bossbar.overlay", "PROGRESS").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return BossBar.Overlay.PROGRESS;
        }
    }

    // ------------------------------------------------------------------ helpers

    private Audience audienceFor(Player owner) {
        return owner != null ? owner : Bukkit.getServer();
    }

    private void broadcast(String key, TagResolver... tags) {
        Bukkit.getServer().sendMessage(messages.prefixed(key, tags));
    }

    private void playSound(Audience audience, String path) {
        String raw = plugin.getConfig().getString(path, "");
        if (raw == null || raw.isBlank()) {
            return;
        }
        try {
            audience.playSound(Sound.sound(Key.key(raw.trim().toLowerCase(Locale.ROOT)), Sound.Source.MASTER, 1f, 1f));
        } catch (Exception e) {
            plugin.getLogger().warning("Invalid sound '" + raw + "' at " + path);
        }
    }

    public static String percent(Progress progress) {
        if (progress.total() == 0) {
            return "100";
        }
        return String.format(Locale.ROOT, "%.1f", progress.finishedCount() * 100.0 / progress.total());
    }

    /** Item name with hover tooltip, for chat. */
    public static TagResolver item(Target target) {
        return Placeholder.component("item", target.name().hoverEvent(target.icon()));
    }

    /** Item name without hover, for boss bars and titles. */
    public static TagResolver itemPlain(Target target) {
        return Placeholder.component("item", target.name());
    }

    public static String formatTime(long ms) {
        long seconds = ms / 1000;
        long days = seconds / 86_400;
        long hours = (seconds % 86_400) / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (days > 0) {
            return String.format(Locale.ROOT, "%dd %02d:%02d:%02d", days, hours, minutes, secs);
        }
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, secs);
    }

    // ------------------------------------------------------------------ persistence

    public void load() {
        seed = ThreadLocalRandom.current().nextLong();
        if (!dataFile.exists()) {
            shared = Progress.create(pool, seed);
            return;
        }
        YamlConfiguration data = YamlConfiguration.loadConfiguration(dataFile);
        seed = data.getLong("seed", seed);
        started = data.getBoolean("started", false);
        running = data.getBoolean("running", false);
        elapsedMs = data.getLong("elapsed-ms", 0);
        Mode savedMode = Mode.parse(data.getString("mode"));

        ConfigurationSection sharedSection = data.getConfigurationSection("shared");
        shared = sharedSection != null ? Progress.load(sharedSection, byId::get) : Progress.create(pool, seed);
        shared.normalize(pool, seed);

        ConfigurationSection players = data.getConfigurationSection("players");
        if (players != null) {
            for (String id : players.getKeys(false)) {
                ConfigurationSection section = players.getConfigurationSection(id);
                if (section == null) {
                    continue;
                }
                try {
                    UUID uuid = UUID.fromString(id);
                    names.put(uuid, section.getString("name", id));
                    ConfigurationSection progressSection = section.getConfigurationSection("progress");
                    if (progressSection != null) {
                        Progress progress = Progress.load(progressSection, byId::get);
                        progress.normalize(pool, seed);
                        individual.put(uuid, progress);
                    }
                } catch (IllegalArgumentException ignored) {
                    // not a UUID
                }
            }
        }

        if (savedMode != null && savedMode != mode && started) {
            plugin.getLogger().warning("Saved challenge was in " + savedMode.id() + " mode but config.yml says "
                    + mode.id() + ". Starting fresh in " + mode.id() + " mode.");
            resetState(ThreadLocalRandom.current().nextLong());
        }
    }

    public void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    public void save() {
        YamlConfiguration data = new YamlConfiguration();
        data.set("mode", mode.id());
        data.set("seed", seed);
        data.set("started", started);
        data.set("running", running);
        data.set("elapsed-ms", elapsedMs);
        if (shared != null) {
            shared.save(data.createSection("shared"));
        }
        ConfigurationSection players = data.createSection("players");
        for (Map.Entry<UUID, Progress> e : individual.entrySet()) {
            ConfigurationSection section = players.createSection(e.getKey().toString());
            section.set("name", names.getOrDefault(e.getKey(), "?"));
            e.getValue().save(section.createSection("progress"));
        }
        String content = data.saveToString();
        dirty = false;
        try {
            Files.createDirectories(dataFile.getParentFile().toPath());
            File tmp = new File(dataFile.getParentFile(), "data.yml.tmp");
            Files.writeString(tmp.toPath(), content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), dataFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            dirty = true;
            plugin.getLogger().log(Level.WARNING, "Could not save data.yml", e);
        }
    }

    public List<Target> pool() {
        return new ArrayList<>(pool);
    }
}
