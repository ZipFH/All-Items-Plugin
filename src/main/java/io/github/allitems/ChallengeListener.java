package io.github.allitems;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Menu protection, quick progress checks and per-player bookkeeping. */
public final class ChallengeListener implements Listener {

    private final AllItemsPlugin plugin;

    public ChallengeListener(AllItemsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ItemListGui gui)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player
                && event.getClickedInventory() == event.getView().getTopInventory()) {
            int slot = event.getRawSlot();
            // reopening the menu inside the click event is not allowed, so do it next tick
            plugin.getServer().getScheduler().runTask(plugin, () -> gui.handleClick(player, slot));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ItemListGui) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player) {
            plugin.requestCheck();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        plugin.requestCheck();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getCurrentItem() != null && event.getCurrentItem().getType() != Material.AIR) {
            plugin.requestCheck();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        ChallengeManager manager = plugin.manager();
        if (manager.isStarted()) {
            Progress progress = manager.progressFor(event.getPlayer());
            Material target = progress.current();
            if (target != null) {
                plugin.messages().send(event.getPlayer(), "next-target", ChallengeManager.item(target));
            }
        }
        plugin.requestCheck();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.manager().forgetBar(event.getPlayer().getUniqueId());
    }
}
