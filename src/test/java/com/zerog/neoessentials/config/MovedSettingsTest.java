package com.zerog.neoessentials.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MovedSettingsTest {
    private static JsonObject config() {
        return JsonParser.parseString("""
            {"economy": {"sellMultiplier": 1.5, "allowSellNamedItems": true, "useExternalEconomy": true},
             "shop": {"confirmAbove": 500}, "chat": {"enabled": true}}
            """).getAsJsonObject();
    }

    @Test void removesOnlyTheNamedKeys() {
        JsonObject root = config();
        assertTrue(MovedSettings.removeFrom(root, "economy", "sellMultiplier", "allowSellNamedItems"));
        assertEquals(JsonParser.parseString("{\"useExternalEconomy\": true}"), root.get("economy"), "the setting that stays in the main config");
        assertTrue(root.has("shop") && root.has("chat"));
    }

    @Test void removesAWholeSection() {
        JsonObject root = config();
        assertTrue(MovedSettings.removeFrom(root, "shop"));
        assertFalse(root.has("shop"));
        assertTrue(root.has("economy") && root.has("chat"));
    }

    @Test void nothingToRemoveChangesNothing() {
        JsonObject root = config();
        assertFalse(MovedSettings.removeFrom(root, "crateSettings"));
        assertFalse(MovedSettings.removeFrom(root, "economy", "notThere"));
        assertEquals(config(), root);
    }
}
