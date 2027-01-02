package com.zerog.neoessentials.shop;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Block names shown in shop messages and the owner window; seen live as "%s%sIron Barrel". */
class BlockNamesTest {
    static final String KEY = "block.sophisticatedstorage.iron_barrel";

    @Test void aTemplateNameLosesItsBlanks() {
        assertEquals("Iron Barrel", BlockNames.withoutBlanks("%s%sIron Barrel"));
        assertEquals("Limited Barrel I", BlockNames.withoutBlanks("Limited %s%sBarrel I"));
        assertEquals("Chest", BlockNames.withoutBlanks("%1$s Chest"));
    }

    @Test void theItemsNameWinsWhenItReadsAsAName() {
        assertEquals(Optional.of("Spruce Iron Barrel"),
            BlockNames.pick("Spruce Iron Barrel", "item." + KEY, "%s%sIron Barrel", KEY));
    }

    @Test void aTemplateFromBothIsCleanedNotShownRaw() {
        assertEquals(Optional.of("Iron Barrel"), BlockNames.pick("%s%sIron Barrel", KEY, "%s%sIron Barrel", KEY));
    }

    @Test void aPlainBlockNameIsKept() {
        assertEquals(Optional.of("Chest"), BlockNames.pick("Chest", "block.minecraft.chest", "Chest", "block.minecraft.chest"));
    }

    @Test void aMissingLanguageFileFallsThroughToTheId() {
        assertEquals(Optional.empty(), BlockNames.pick(KEY, KEY, KEY, KEY));
        assertEquals(Optional.empty(), BlockNames.pick("", "", "%s%s", KEY));
    }
}
