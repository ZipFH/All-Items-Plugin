package io.github.allitems;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;

public final class AllItemsPlugin extends JavaPlugin {

    private Messages messages;
    private ChallengeManager manager;
    private BukkitTask tickTask;
    private BukkitTask saveTask;
    private boolean checkRequested;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load(getConfig().getString("language", "en"));

        manager = new ChallengeManager(this, messages);
        manager.applyConfig();
        manager.rebuildPool();
        manager.load();
        getLogger().info("Item pool: " + manager.poolSize() + " obtainable items, mode " + manager.mode().id() + ".");

        getServer().getPluginManager().registerEvents(new ChallengeListener(this), this);
        registerCommand("allitems", "All Items Challenge", List.of("ai", "aic"), new AllItemsCommand(this));

        startTasks();
        // a check right after a pickup or craft, without waiting for the next interval
        getServer().getScheduler().runTaskTimer(this, () -> {
            if (checkRequested) {
                checkRequested = false;
                manager.check();
            }
        }, 1L, 1L);
        // save at most every 30 seconds when something changed
        saveTask = getServer().getScheduler().runTaskTimer(this, manager::saveIfDirty, 600L, 600L);
    }

    private void startTasks() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        long interval = Math.max(1, getConfig().getLong("check-interval-ticks", 10));
        tickTask = getServer().getScheduler().runTaskTimer(this, manager::tick, interval, interval);
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.hideAllBars();
            manager.save();
        }
        if (saveTask != null) {
            saveTask.cancel();
        }
    }

    public void reloadAll() {
        reloadConfig();
        messages.load(getConfig().getString("language", "en"));
        manager.applyConfig();
        manager.rebuildPool();
        manager.save();
        startTasks();
    }

    public void requestCheck() {
        checkRequested = true;
    }

    public Messages messages() {
        return messages;
    }

    public ChallengeManager manager() {
        return manager;
    }
}
