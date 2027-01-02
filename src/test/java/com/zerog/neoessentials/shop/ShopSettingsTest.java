package com.zerog.neoessentials.shop;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** The shop settings moved from the main config's shop section (items.json after a split) into shops.json. */
class ShopSettingsTest {
    @TempDir Path dir;

    private static final String OLD_SECTION = """
        {"confirmAbove": 250, "protectChestsFromAutomation": false, "maxShopsPerPlayer": -1,
         "csvImportPath": "exports/prices.csv",
         "pricing": {"enabled": true, "bulkTiers": [{"minQuantity": 8, "discountPercent": 2.0}]}}
        """;

    private static JsonObject json(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    @Test void aNewShopsJsonTakesTheOldValues() throws IOException {
        Path file = dir.resolve("shops.json");
        ShopSettings s = ShopSettings.loadOrCreate(file, JsonParser.parseString(OLD_SECTION).getAsJsonObject());
        assertEquals(new BigDecimal("250"), s.confirmAbove());
        assertFalse(s.protectChestsFromAutomation());
        assertEquals(-1, s.maxShopsPerPlayer(), "unlimited stays unlimited");
        assertEquals(5, s.stockLowThreshold(), "not set before: the old default");
        assertEquals("exports/prices.csv", s.csvFile(), "csvImportPath carried over");
        assertTrue(s.priceRules().enabled());
        JsonObject written = json(file);
        assertEquals(250, written.get("confirmAbove").getAsInt());
        assertEquals("exports/prices.csv", written.get("csvFile").getAsString());
        assertEquals(8, written.getAsJsonObject("pricing").getAsJsonArray("bulkTiers").get(0).getAsJsonObject().get("minQuantity").getAsInt());
    }

    @Test void aNewServerGetsEverySettingWithTheOldDefaults() throws IOException {
        Path file = dir.resolve("shops.json");
        ShopSettings s = ShopSettings.loadOrCreate(file, null);
        assertEquals(ShopSettings.defaults(), s);
        assertEquals(new BigDecimal("1000"), s.confirmAbove());
        assertEquals(10, s.maxShopsPerPlayer());
        assertTrue(s.protectChestsFromAutomation());
        assertEquals(ShopSettings.DEFAULT_CSV_FILE, s.csvFile());
        assertFalse(s.priceRules().enabled(), "price rules written out but off");
        JsonObject written = json(file);
        for (String key : new String[] {"confirmAbove", "maxShopsPerPlayer", "stockLowThreshold", "protectChestsFromAutomation", "csvFile", "pricing"}) {
            assertTrue(written.has(key), key + " is in the file for the owner to see");
        }
    }

    @Test void madeOnceThenTheOldSectionNoLongerCounts() throws IOException {
        Path file = dir.resolve("shops.json");
        ShopSettings.loadOrCreate(file, JsonParser.parseString(OLD_SECTION).getAsJsonObject());
        ShopSettings again = ShopSettings.loadOrCreate(file, JsonParser.parseString("{\"confirmAbove\": 9}").getAsJsonObject());
        assertEquals(new BigDecimal("250"), again.confirmAbove());
    }

    @Test void aMissingKeyIsWrittenInAndAnUnusableValueGetsItsDefault() throws IOException {
        Path file = dir.resolve("shops.json");
        Files.writeString(file, "{\"version\": 1, \"confirmAbove\": \"lots\", \"maxShopsPerPlayer\": 3}");
        ShopSettings s = ShopSettings.loadOrCreate(file, null);
        assertEquals(new BigDecimal("1000"), s.confirmAbove(), "unusable: the default");
        assertEquals(3, s.maxShopsPerPlayer());
        JsonObject after = json(file);
        assertEquals("lots", after.get("confirmAbove").getAsString(), "the owner's value is never written over");
        assertTrue(after.has("protectChestsFromAutomation") && after.has("pricing"), "missing settings written in");
    }

    @Test void aBrokenFileIsRefused() throws IOException {
        Path file = dir.resolve("shops.json");
        Files.writeString(file, "{ not json");
        assertThrows(IOException.class, () -> ShopSettings.loadOrCreate(file, null));
    }
}
