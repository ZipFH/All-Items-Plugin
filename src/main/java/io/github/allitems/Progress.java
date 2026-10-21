package io.github.allitems;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * One queue of items in a fixed random order. Everything before {@link #index} is finished
 * (collected or skipped); the item at {@code index} is the current target.
 */
public final class Progress {

    public record Entry(String player, long challengeTimeMs, long epochMs) {
    }

    private final List<Material> order = new ArrayList<>();
    private final Map<Material, Entry> collected = new LinkedHashMap<>();
    private final List<Material> skipped = new ArrayList<>();
    private int index;
    private long completedAtMs = -1;

    public static Progress create(List<Material> pool, long seed) {
        Progress progress = new Progress();
        progress.order.addAll(pool);
        Collections.shuffle(progress.order, new Random(seed));
        return progress;
    }

    public Material current() {
        return index < order.size() ? order.get(index) : null;
    }

    public boolean isComplete() {
        return index >= order.size();
    }

    public int total() {
        return order.size();
    }

    public int collectedCount() {
        return collected.size();
    }

    public int finishedCount() {
        return Math.min(index, order.size());
    }

    public List<Material> skipped() {
        return Collections.unmodifiableList(skipped);
    }

    public Map<Material, Entry> collected() {
        return Collections.unmodifiableMap(collected);
    }

    public long completedAtMs() {
        return completedAtMs;
    }

    /** Items not collected yet: the current target and the rest of the queue, then skipped items. */
    public List<Material> remaining() {
        List<Material> out = new ArrayList<>(order.subList(Math.min(index, order.size()), order.size()));
        out.addAll(skipped);
        return out;
    }

    public List<Material> upcoming(int count) {
        int from = Math.min(index + 1, order.size());
        int to = Math.min(from + Math.max(0, count), order.size());
        return new ArrayList<>(order.subList(from, to));
    }

    public int queuePosition(Material material) {
        int pos = order.indexOf(material);
        return pos < index ? -1 : pos - index + 1;
    }

    public void collect(Material material, String player, long challengeTimeMs) {
        collected.put(material, new Entry(player, challengeTimeMs, System.currentTimeMillis()));
        index++;
        markCompleteIfDone(challengeTimeMs);
    }

    public void skip(long challengeTimeMs) {
        Material current = current();
        if (current == null) {
            return;
        }
        skipped.add(current);
        index++;
        markCompleteIfDone(challengeTimeMs);
    }

    private void markCompleteIfDone(long challengeTimeMs) {
        if (isComplete() && completedAtMs < 0) {
            completedAtMs = challengeTimeMs;
        }
    }

    /**
     * Brings a saved queue in line with the current item pool: finished items stay where they are,
     * items no longer in the pool are dropped, and new items (for example after a Minecraft update)
     * are shuffled into the part of the queue that is still ahead.
     */
    public void normalize(List<Material> pool, long seed) {
        Set<Material> poolSet = new HashSet<>(pool);
        int cut = Math.min(index, order.size());

        List<Material> head = new ArrayList<>();
        for (Material material : order.subList(0, cut)) {
            if (poolSet.contains(material)) {
                head.add(material);
            }
        }
        collected.keySet().retainAll(poolSet);
        skipped.retainAll(poolSet);

        Set<Material> seen = new HashSet<>(head);
        List<Material> tail = new ArrayList<>();
        for (Material material : order.subList(cut, order.size())) {
            if (poolSet.contains(material) && seen.add(material)) {
                tail.add(material);
            }
        }
        List<Material> added = new ArrayList<>();
        for (Material material : pool) {
            if (seen.add(material)) {
                added.add(material);
            }
        }
        Random random = new Random(seed ^ (31L * pool.size()));
        Collections.shuffle(added, random);
        for (Material material : added) {
            tail.add(random.nextInt(tail.size() + 1), material);
        }

        order.clear();
        order.addAll(head);
        order.addAll(tail);
        index = head.size();
        if (!isComplete()) {
            completedAtMs = -1;
        }
    }

    public void save(ConfigurationSection section) {
        section.set("order", order.stream().map(m -> m.getKey().getKey()).toList());
        section.set("index", index);
        section.set("skipped", skipped.stream().map(m -> m.getKey().getKey()).toList());
        section.set("completed-at", completedAtMs);
        ConfigurationSection col = section.createSection("collected");
        for (Map.Entry<Material, Entry> e : collected.entrySet()) {
            ConfigurationSection item = col.createSection(e.getKey().getKey().getKey());
            item.set("player", e.getValue().player());
            item.set("time", e.getValue().challengeTimeMs());
            item.set("at", e.getValue().epochMs());
        }
    }

    public static Progress load(ConfigurationSection section) {
        Progress progress = new Progress();
        Set<Material> unique = new LinkedHashSet<>();
        for (String key : section.getStringList("order")) {
            Material material = Material.matchMaterial(key);
            if (material != null) {
                unique.add(material);
            }
        }
        progress.order.addAll(unique);
        progress.index = Math.max(0, Math.min(section.getInt("index"), progress.order.size()));
        for (String key : section.getStringList("skipped")) {
            Material material = Material.matchMaterial(key);
            if (material != null && !progress.skipped.contains(material)) {
                progress.skipped.add(material);
            }
        }
        progress.completedAtMs = section.getLong("completed-at", -1);
        ConfigurationSection col = section.getConfigurationSection("collected");
        if (col != null) {
            for (String key : col.getKeys(false)) {
                Material material = Material.matchMaterial(key);
                ConfigurationSection item = col.getConfigurationSection(key);
                if (material != null && item != null) {
                    progress.collected.put(material, new Entry(
                            item.getString("player", "?"), item.getLong("time"), item.getLong("at")));
                }
            }
        }
        return progress;
    }
}
