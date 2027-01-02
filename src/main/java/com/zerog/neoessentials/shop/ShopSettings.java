package com.zerog.neoessentials.shop;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.zerog.neoessentials.bank.SettingsFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The settings in {@code config/neoessentials/shops.json}, for sign shops and NPC shops. Before
 * this file they were the {@code shop} section of the main config ({@code items.json} after a
 * split); the first time, this file is made from that section ({@link #loadOrCreate}).
 *
 * @param confirmAbove                buying anything that costs more than this needs a second click
 *                                    within 5 seconds; 0 never asks
 * @param maxShopsPerPlayer           how many sign shops one player may own; below 0 is no limit
 * @param stockLowThreshold           at this many items or fewer the owner is told the shop runs low
 * @param protectChestsFromAutomation hoppers and pipes can't take items out of a player shop's
 *                                    storage ({@link ShopChestGuard})
 * @param csvFile                     the file {@code /chestshop export} writes and {@code import}
 *                                    reads, from the server folder
 * @param pricing                     optional price rules ({@link Pricing}); off unless {@code enabled}
 */
public record ShopSettings(int version, BigDecimal confirmAbove, int maxShopsPerPlayer, int stockLowThreshold,
                           boolean protectChestsFromAutomation, String csvFile, JsonObject pricing) {
    private static final Logger LOGGER = LoggerFactory.getLogger(ShopSettings.class);
    private static final int VERSION = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    /** Where the price export goes unless set: with the other shop data, not the config. */
    public static final String DEFAULT_CSV_FILE = "neoessentials/shops/shop_prices.csv";

    public static ShopSettings defaults() { return fromOldConfig(null); }

    /** From the old {@code shop} section of the main config; missing or unusable values get the default. */
    static ShopSettings fromOldConfig(JsonObject old) {
        JsonObject o = old == null ? new JsonObject() : old;
        JsonObject pricing = o.has("pricing") && o.get("pricing").isJsonObject() ? o.getAsJsonObject("pricing").deepCopy() : defaultPricing();
        return new ShopSettings(VERSION, decimal(o, "confirmAbove", BigDecimal.valueOf(1000)), whole(o, "maxShopsPerPlayer", 10),
            whole(o, "stockLowThreshold", 5), flag(o, "protectChestsFromAutomation", true),
            text(o, "csvImportPath", DEFAULT_CSV_FILE), pricing);
    }

    /**
     * Reads shops.json. The first time, when it doesn't exist yet, it is made from the old
     * {@code shop} section of the main config. A file from an older version gets the settings it
     * lacks written in ({@link SettingsFile}). A value that can't be used gets its default and is
     * logged; the file is never rewritten over it.
     *
     * @param oldShopSection the old {@code shop} section of the main config, or null
     */
    public static ShopSettings loadOrCreate(Path file, JsonObject oldShopSection) throws IOException {
        if (Files.exists(file)) {
            String text = Files.readString(file);
            ShopSettings settings = read(file, text);
            SettingsFile.complete(file, text, settings.toJson(), GSON);
            return settings;
        }
        ShopSettings settings = fromOldConfig(oldShopSection);
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, GSON.toJson(settings.toJson()));
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return settings;
    }

    private static ShopSettings read(Path file, String text) throws IOException {
        JsonObject o;
        try {
            JsonReader reader = new JsonReader(new StringReader(text));
            reader.setLenient(true);
            o = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException(file.getFileName() + " is not valid JSON: " + e.getMessage(), e);
        }
        ShopSettings defaults = defaults();
        JsonObject pricing = defaults.pricing;
        if (o.has("pricing")) {
            if (o.get("pricing").isJsonObject()) pricing = o.getAsJsonObject("pricing");
            else LOGGER.warn("pricing in {} is not a section; price rules are off", file.getFileName());
        }
        return new ShopSettings(whole(o, "version", VERSION),
            checked(file, o, "confirmAbove", () -> decimal(o, "confirmAbove", null), defaults.confirmAbove),
            checked(file, o, "maxShopsPerPlayer", () -> whole(o, "maxShopsPerPlayer", Integer.MIN_VALUE), defaults.maxShopsPerPlayer),
            checked(file, o, "stockLowThreshold", () -> whole(o, "stockLowThreshold", Integer.MIN_VALUE), defaults.stockLowThreshold),
            checked(file, o, "protectChestsFromAutomation", () -> strictFlag(o, "protectChestsFromAutomation"), defaults.protectChestsFromAutomation),
            checked(file, o, "csvFile", () -> text(o, "csvFile", null), defaults.csvFile),
            pricing);
    }

    /** The settings as the file holds them, in a fixed order. */
    JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("version", version);
        o.addProperty("confirmAbove", confirmAbove);
        o.addProperty("maxShopsPerPlayer", maxShopsPerPlayer);
        o.addProperty("stockLowThreshold", stockLowThreshold);
        o.addProperty("protectChestsFromAutomation", protectChestsFromAutomation);
        o.addProperty("csvFile", csvFile);
        o.add("pricing", pricing == null ? defaultPricing() : pricing.deepCopy());
        return o;
    }

    /** The price rules; off if the section can't be used, which is logged. */
    Pricing priceRules() {
        try {
            return Pricing.from(pricing);
        } catch (RuntimeException e) {
            LOGGER.error("pricing in shops.json can't be used, so prices are not adjusted: {}", e.getMessage());
            return Pricing.OFF;
        }
    }

    /** The shipped example: every rule written out, all off until {@code enabled} is true. */
    static JsonObject defaultPricing() {
        JsonObject pricing = new JsonObject();
        pricing.addProperty("enabled", false);
        JsonObject supplyDemand = new JsonObject();
        supplyDemand.addProperty("enabled", true);
        supplyDemand.addProperty("maxStock", 500);
        supplyDemand.addProperty("minMultiplier", 0.8);
        supplyDemand.addProperty("maxMultiplier", 2.0);
        pricing.add("supplyDemand", supplyDemand);
        JsonObject timeDiscount = new JsonObject();
        timeDiscount.addProperty("enabled", true);
        timeDiscount.addProperty("startHour", 12);
        timeDiscount.addProperty("endHour", 14);
        timeDiscount.addProperty("discountPercent", 10.0);
        pricing.add("timeDiscount", timeDiscount);
        JsonArray tiers = new JsonArray();
        tiers.add(tier(16, 5.0));
        tiers.add(tier(64, 10.0));
        pricing.add("bulkTiers", tiers);
        return pricing;
    }

    private static JsonObject tier(int minQuantity, double percent) {
        JsonObject tier = new JsonObject();
        tier.addProperty("minQuantity", minQuantity);
        tier.addProperty("discountPercent", percent);
        return tier;
    }

    /** The value, or the default with a warning if the key is there but its value can't be used. */
    private static <T> T checked(Path file, JsonObject o, String key, java.util.function.Supplier<T> value, T fallback) {
        if (!o.has(key)) return fallback;
        T v = value.get();
        boolean unusable = v == null || (v instanceof Integer i && i == Integer.MIN_VALUE);
        if (unusable) {
            LOGGER.warn("{} in {} can't be used ({}); using {}", key, file.getFileName(), o.get(key), fallback);
            return fallback;
        }
        return v;
    }

    private static BigDecimal decimal(JsonObject o, String key, BigDecimal fallback) {
        try {
            if (o.has(key)) {
                BigDecimal v = o.get(key).getAsBigDecimal();
                return v.signum() < 0 ? fallback : v;
            }
        } catch (RuntimeException unusable) {
            // The default, as the old code did.
        }
        return fallback;
    }

    private static int whole(JsonObject o, String key, int fallback) {
        try {
            if (o.has(key)) return o.get(key).getAsInt();
        } catch (RuntimeException unusable) {
            // The default, as the old code did.
        }
        return fallback;
    }

    private static boolean flag(JsonObject o, String key, boolean fallback) {
        Boolean v = strictFlag(o, key);
        return v == null ? fallback : v;
    }

    /** true or false only; anything else is null. */
    private static Boolean strictFlag(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) return null;
        return e.getAsBoolean();
    }

    private static String text(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && !e.getAsString().isBlank() ? e.getAsString() : fallback;
    }
}
