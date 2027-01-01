package com.zerog.neoessentials.bank;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** The /sell settings moved from the main config's economy section into bank.json. */
class SellSettingsTest {
    @TempDir Path dir;

    private static JsonObject oldEconomy(String multiplier, boolean named) {
        return JsonParser.parseString("{\"sellMultiplier\": " + multiplier + ", \"allowSellNamedItems\": " + named
            + ", \"useExternalEconomy\": false}").getAsJsonObject();
    }

    @Test void aNewBankJsonTakesTheOldSellSettings() throws IOException {
        Path file = dir.resolve("bank.json");
        BankSettings s = BankSettings.loadOrCreate(file, dir.resolve("economy.json"), oldEconomy("1.5", true));
        assertEquals(new BigDecimal("1.5"), s.sell().multiplier());
        assertTrue(s.sell().allowNamedItems());
        JsonObject sell = SettingsFileTest.json(file).getAsJsonObject("sell");
        assertEquals(new BigDecimal("1.5"), sell.get("multiplier").getAsBigDecimal());
        assertTrue(sell.get("allowNamedItems").getAsBoolean());
    }

    @Test void aBankJsonWithoutSellGetsTheOldValuesWrittenIn() throws IOException {
        Path file = dir.resolve("bank.json");
        Files.writeString(file, SettingsFileTest.OLD_BANK_JSON);
        BankSettings s = BankSettings.loadOrCreate(file, dir.resolve("economy.json"), oldEconomy("0.5", false));
        assertEquals(new BigDecimal("0.5"), s.sell().multiplier());
        assertEquals(new BigDecimal("0.5"), SettingsFileTest.json(file).getAsJsonObject("sell").get("multiplier").getAsBigDecimal());
    }

    @Test void aBankJsonWithSellKeepsItsOwnValues() throws IOException {
        Path file = dir.resolve("bank.json");
        BankSettings.loadOrCreate(file, dir.resolve("economy.json"), oldEconomy("2.0", true));
        BankSettings again = BankSettings.loadOrCreate(file, dir.resolve("economy.json"), oldEconomy("3.0", false));
        assertEquals(new BigDecimal("2.0"), again.sell().multiplier(), "made once; the old section no longer counts");
        assertTrue(again.sell().allowNamedItems());
    }

    @Test void withoutOldValuesTheOldDefaultsApply() throws IOException {
        BankSettings s = BankSettings.loadOrCreate(dir.resolve("bank.json"), dir.resolve("economy.json"), null);
        assertEquals(BankSettings.Sell.DEFAULT, s.sell());
        assertEquals(BankSettings.Sell.DEFAULT, BankSettings.Sell.fromOldConfig(oldEconomy("\"lots\"", false)), "unusable multiplier");
        assertEquals(BigDecimal.ONE, BankSettings.Sell.fromOldConfig(oldEconomy("-1", false)).multiplier(), "negative multiplier");
    }

    @Test void aNegativeMultiplierInBankJsonIsRefused() throws IOException {
        Path file = dir.resolve("bank.json");
        BankSettings.loadOrCreate(file, dir.resolve("economy.json"), null);
        JsonObject json = SettingsFileTest.json(file);
        json.getAsJsonObject("sell").addProperty("multiplier", -2);
        Files.writeString(file, json.toString());
        assertThrows(IOException.class, () -> BankSettings.loadOrCreate(file, dir.resolve("economy.json"), null));
    }
}
