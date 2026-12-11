package io.github.allitems;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Paginated chest menu listing missing or collected items. */
public final class ItemListGui implements InventoryHolder {

    private static final int PAGE_SIZE = 45;
    private static final int SLOT_PREVIOUS = 45;
    private static final int SLOT_TOGGLE = 48;
    private static final int SLOT_PAGE = 49;
    private static final int SLOT_NEXT = 53;

    private final Messages messages;
    private final Progress progress;
    private final boolean collectedView;
    private final int page;
    private final int pages;
    private final Inventory inventory;

    private ItemListGui(Messages messages, Progress progress, boolean collectedView, int requestedPage) {
        this.messages = messages;
        this.progress = progress;
        this.collectedView = collectedView;

        List<ItemStack> entries = collectedView ? collectedEntries() : remainingEntries();
        this.pages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        this.page = Math.max(0, Math.min(requestedPage, pages - 1));

        Component title = messages.get(collectedView ? "gui-title-collected" : "gui-title-remaining",
                Placeholder.unparsed("count", String.valueOf(entries.size())));
        this.inventory = Bukkit.createInventory(this, 54, title);

        int from = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE && from + i < entries.size(); i++) {
            inventory.setItem(i, entries.get(from + i));
        }
        if (page > 0) {
            inventory.setItem(SLOT_PREVIOUS, button(Material.ARROW, messages.get("gui-previous")));
        }
        if (page < pages - 1) {
            inventory.setItem(SLOT_NEXT, button(Material.ARROW, messages.get("gui-next")));
        }
        inventory.setItem(SLOT_PAGE, button(Material.PAPER, messages.get("gui-page",
                Placeholder.unparsed("page", String.valueOf(page + 1)),
                Placeholder.unparsed("pages", String.valueOf(pages)))));
        inventory.setItem(SLOT_TOGGLE, button(collectedView ? Material.BARRIER : Material.CHEST,
                messages.get(collectedView ? "gui-switch-remaining" : "gui-switch-collected")));
    }

    public static void open(Player player, Messages messages, Progress progress, boolean collectedView, int page) {
        player.openInventory(new ItemListGui(messages, progress, collectedView, page).getInventory());
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void handleClick(Player player, int rawSlot) {
        switch (rawSlot) {
            case SLOT_PREVIOUS -> {
                if (page > 0) {
                    open(player, messages, progress, collectedView, page - 1);
                }
            }
            case SLOT_NEXT -> {
                if (page < pages - 1) {
                    open(player, messages, progress, collectedView, page + 1);
                }
            }
            case SLOT_TOGGLE -> open(player, messages, progress, !collectedView, 0);
            default -> {
                // item icons are display-only
            }
        }
    }

    private List<ItemStack> remainingEntries() {
        List<ItemStack> out = new ArrayList<>();
        Target current = progress.current();
        List<Target> skipped = progress.skipped();
        for (Target material : progress.remaining()) {
            List<Component> lore = new ArrayList<>();
            if (material == current) {
                lore.add(messages.get("gui-lore-current"));
            } else if (skipped.contains(material)) {
                lore.add(messages.get("gui-lore-skipped"));
            } else {
                lore.add(messages.get("gui-lore-position",
                        Placeholder.unparsed("position", String.valueOf(progress.queuePosition(material)))));
            }
            out.add(icon(material, lore));
        }
        return out;
    }

    private List<ItemStack> collectedEntries() {
        List<Map.Entry<Target, Progress.Entry>> list = new ArrayList<>(progress.collected().entrySet());
        List<ItemStack> out = new ArrayList<>(list.size());
        for (int i = list.size() - 1; i >= 0; i--) { // newest first
            Map.Entry<Target, Progress.Entry> e = list.get(i);
            out.add(icon(e.getKey(), List.of(
                    messages.get("gui-lore-collected-by", Placeholder.unparsed("player", e.getValue().player())),
                    messages.get("gui-lore-collected-at",
                            Placeholder.unparsed("time", ChallengeManager.formatTime(e.getValue().challengeTimeMs()))))));
        }
        return out;
    }

    private static ItemStack icon(Target target, List<Component> lore) {
        ItemStack stack = target.icon();
        stack.editMeta(meta -> {
            meta.displayName(noItalic(target.name()));
            meta.lore(lore.stream().map(ItemListGui::noItalic).toList());
        });
        return stack;
    }

    private static ItemStack button(Material material, Component name) {
        ItemStack stack = ItemStack.of(material);
        stack.editMeta(meta -> meta.displayName(noItalic(name)));
        return stack;
    }

    private static Component noItalic(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
