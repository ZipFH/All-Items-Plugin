package io.github.allitems;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.function.Predicate;

/**
 * One item of the challenge: either a plain item type (id "stone") or a variant of one,
 * such as a potion type or goat horn sound (id "potion/swiftness", "goat_horn/ponder_goat_horn").
 * Two targets are equal when their ids are equal.
 */
public final class Target {

    private final String id;
    private final Material material;
    private final ItemStack icon;
    private final Component name;
    private final Predicate<ItemStack> matcher;
    private final Component sprite;

    private Target(String id, Material material, ItemStack icon, Component name, Predicate<ItemStack> matcher,
                   Component sprite) {
        this.id = id;
        this.material = material;
        this.icon = icon;
        this.name = name;
        this.matcher = matcher;
        this.sprite = sprite;
    }

    /** A plain item: any stack of this type counts. */
    public static Target plain(Material material, Component name, Component sprite) {
        return new Target(material.getKey().getKey(), material, ItemStack.of(material), name, stack -> true, sprite);
    }

    /** A variant: only stacks of this type that pass the matcher count. */
    public static Target variant(String id, ItemStack icon, Component name, Predicate<ItemStack> matcher,
                                 Component sprite) {
        return new Target(id, icon.getType(), icon, name, matcher, sprite);
    }

    public String id() {
        return id;
    }

    public Component name() {
        return name;
    }

    /** The item's texture as an inline text image, or {@link Component#empty()} if there is none. */
    public Component sprite() {
        return sprite;
    }

    /** A fresh copy of the display item. */
    public ItemStack icon() {
        return icon.clone();
    }

    public boolean matches(ItemStack stack) {
        return stack != null && stack.getType() == material && !stack.isEmpty() && matcher.test(stack);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Target other && other.id.equals(id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return id;
    }
}
