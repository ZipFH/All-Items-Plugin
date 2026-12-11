package io.github.allitems;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.Random;
import java.util.Set;

/**
 * One queue of items in a fixed random order. Everything before {@link #index} is finished
 * (collected or skipped); the item at {@code index} is the current target.
 */
public final class Progress {

    public record Entry(String player, long challengeTimeMs, long epochMs) {
    }

    private final List<Target> order = new ArrayList<>();
    private final Map<Target, Entry> collected = new LinkedHashMap<>();
    private final List<Target> skipped = new ArrayList<>();
    private int index;
    private long completedAtMs = -1;

    public static Progress create(List<Target> pool, long seed) {
        Progress progress = new Progress();
        progress.order.addAll(pool);
        Collections.shuffle(progress.order, new Random(seed));
        return progress;
    }

    public Target current() {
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

    public List<Target> skipped() {
        return Collections.unmodifiableList(skipped);
    }

    public Map<Target, Entry> collected() {
        return Collections.unmodifiableMap(collected);
    }

    public long completedAtMs() {
        return completedAtMs;
    }

    /** Items not collected yet: the current target and the rest of the queue, then skipped items. */
    public List<Target> remaining() {
        List<Target> out = new ArrayList<>(order.subList(Math.min(index, order.size()), order.size()));
        out.addAll(skipped);
        return out;
    }

    public List<Target> upcoming(int count) {
        int from = Math.min(index + 1, order.size());
        int to = Math.min(from + Math.max(0, count), order.size());
        return new ArrayList<>(order.subList(from, to));
    }

    public int queuePosition(Target target) {
        int pos = order.indexOf(target);
        return pos < index ? -1 : pos - index + 1;
    }

    public void collect(Target target, String player, long challengeTimeMs) {
        collected.put(target, new Entry(player, challengeTimeMs, System.currentTimeMillis()));
        index++;
        markCompleteIfDone(challengeTimeMs);
    }

    public void skip(long challengeTimeMs) {
        Target current = current();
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
    public void normalize(List<Target> pool, long seed) {
        Map<Target, Target> fresh = new LinkedHashMap<>();
        pool.forEach(t -> fresh.put(t, t));
        Set<Target> poolSet = fresh.keySet();
        int cut = Math.min(index, order.size());

        List<Target> head = new ArrayList<>();
        for (Target target : order.subList(0, cut)) {
            if (poolSet.contains(target)) {
                head.add(target);
            }
        }
        // swap in the current pool's instances, so names follow a language reload
        Map<Target, Entry> keptCollected = new LinkedHashMap<>();
        collected.forEach((t, e) -> {
            if (fresh.containsKey(t)) {
                keptCollected.put(fresh.get(t), e);
            }
        });
        collected.clear();
        collected.putAll(keptCollected);
        List<Target> keptSkipped = skipped.stream().filter(fresh::containsKey).map(fresh::get).toList();
        skipped.clear();
        skipped.addAll(keptSkipped);
        head.replaceAll(fresh::get);

        Set<Target> seen = new HashSet<>(head);
        List<Target> tail = new ArrayList<>();
        for (Target target : order.subList(cut, order.size())) {
            if (poolSet.contains(target) && seen.add(target)) {
                tail.add(fresh.get(target));
            }
        }
        List<Target> added = new ArrayList<>();
        for (Target target : pool) {
            if (seen.add(target)) {
                added.add(target);
            }
        }
        Random random = new Random(seed ^ (31L * pool.size()));
        Collections.shuffle(added, random);
        for (Target target : added) {
            tail.add(random.nextInt(tail.size() + 1), target);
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
        section.set("order", order.stream().map(Target::id).toList());
        section.set("index", index);
        section.set("skipped", skipped.stream().map(Target::id).toList());
        section.set("completed-at", completedAtMs);
        ConfigurationSection col = section.createSection("collected");
        for (Map.Entry<Target, Entry> e : collected.entrySet()) {
            ConfigurationSection item = col.createSection(e.getKey().id());
            item.set("player", e.getValue().player());
            item.set("time", e.getValue().challengeTimeMs());
            item.set("at", e.getValue().epochMs());
        }
    }

    /** Loads a saved queue. Ids the lookup does not know are dropped. */
    public static Progress load(ConfigurationSection section, Function<String, Target> lookup) {
        Progress progress = new Progress();
        Set<Target> unique = new LinkedHashSet<>();
        List<String> saved = section.getStringList("order");
        int savedIndex = Math.max(0, section.getInt("index"));
        int index = 0;
        for (int i = 0; i < saved.size(); i++) {
            Target target = lookup.apply(saved.get(i));
            if (target != null && unique.add(target) && i < savedIndex) {
                index++; // keep the index on the same item when unknown ids are dropped
            }
        }
        progress.order.addAll(unique);
        progress.index = index;
        for (String key : section.getStringList("skipped")) {
            Target target = lookup.apply(key);
            if (target != null && !progress.skipped.contains(target)) {
                progress.skipped.add(target);
            }
        }
        progress.completedAtMs = section.getLong("completed-at", -1);
        ConfigurationSection col = section.getConfigurationSection("collected");
        if (col != null) {
            for (String key : col.getKeys(false)) {
                Target target = lookup.apply(key);
                ConfigurationSection item = col.getConfigurationSection(key);
                if (target != null && item != null) {
                    progress.collected.put(target, new Entry(
                            item.getString("player", "?"), item.getLong("time"), item.getLong("at")));
                }
            }
        }
        return progress;
    }
}
