package com.zerog.neoessentials.shop;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

import java.util.Optional;

/**
 * A block's name for shop messages and the owner window, as plain text.
 * <p>
 * Asking the block for its name is not always enough. Some mods' block names are templates that
 * only the item fills in: Sophisticated Storage names its iron barrel {@code "%s%sIron Barrel"},
 * and the blanks hold the wood type. And a server may not have a mod's language file at all, so
 * the name comes back as its translation key. So: the item's name first, then the block's, each
 * only if it reads as a name; then a template with its blanks taken out; the block's id last.
 */
final class BlockNames {
    private BlockNames() {}

    static String of(Block block) {
        Item item = block.asItem();
        String itemName = item == Items.AIR ? "" : new ItemStack(item).getHoverName().getString();
        String itemKey = item == Items.AIR ? "" : item.getDescriptionId();
        String blockName = block.getName().getString();
        return pick(itemName, itemKey, blockName, block.getDescriptionId())
            .orElseGet(() -> BuiltInRegistries.BLOCK.getKey(block).toString());
    }

    /** The first of the two names that reads as a name, or either with its template blanks taken out. */
    static Optional<String> pick(String itemName, String itemKey, String blockName, String blockKey) {
        if (readable(itemName, itemKey)) return Optional.of(itemName);
        if (readable(blockName, blockKey)) return Optional.of(blockName);
        for (String[] candidate : new String[][] {{itemName, itemKey}, {blockName, blockKey}}) {
            String cleaned = withoutBlanks(candidate[0]);
            if (readable(cleaned, candidate[1])) return Optional.of(cleaned);
        }
        return Optional.empty();
    }

    static boolean readable(String name, String key) {
        return name != null && !name.isBlank() && !name.equals(key) && !name.contains("%");
    }

    /** "%s%sIron Barrel" to "Iron Barrel", "Limited %s%sBarrel I" to "Limited Barrel I". */
    static String withoutBlanks(String name) {
        if (name == null) return "";
        return name.replaceAll("%(\\d+\\$)?[sd]", " ").replaceAll("\\s+", " ").trim();
    }
}
