package com.zerog.neoessentials.shop;

import com.zerog.neoessentials.config.MovedSettings;
import com.zerog.neoessentials.money.Economy;
import com.zerog.neoessentials.storage.DataStore;
import com.zerog.neoessentials.storage.StorageManager;
import com.zerog.neoessentials.storage.StoreReadException;
import com.zerog.neoessentials.util.ResourceUtil;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Starts the shops at server start, after the economy and Vault, and stops them before the
 * economy. At the first start the old shop data is imported ({@link ShopImport}).
 *
 * <p>Files: shops in the DataStore collections {@code shop_signs} and {@code shop_npcs}, readable
 * records in {@code neoessentials/shops/records/}. Settings come from
 * {@code config/neoessentials/shops.json} ({@link ShopSettings}), made once from the old
 * {@code shop} section of the main config, which is then removed there ({@link MovedSettings}).
 */
public final class ShopLifecycle {
    private static final Logger LOGGER = LoggerFactory.getLogger(ShopLifecycle.class);

    static final Path SETTINGS = ResourceUtil.getConfigPath("shops.json");
    /** Where the price export was before it moved to {@link ShopSettings#DEFAULT_CSV_FILE}. */
    private static final Path OLD_CSV = ResourceUtil.getConfigPath("shop_prices.csv");

    private static volatile ShopRecords records;
    private static volatile ShopSettings settings = ShopSettings.defaults();
    private static volatile Pricing pricing = Pricing.OFF;
    /** Read at start and reload, not per hopper: the guard is asked many times a second. */
    private static volatile boolean protectChests = true;
    static final Confirmations CONFIRMATIONS = new Confirmations();

    private ShopLifecycle() {}

    /**
     * Tells the economy the shop owners' names, for owners who have not joined since it started:
     * today's shops, and the old {@code chest_shops} records, which are kept unchanged and still
     * name owners whose shops are gone.
     */
    private static void nameOwners(Shops shops, DataStore store) {
        com.zerog.neoessentials.money.Economy economy = com.zerog.neoessentials.money.Economy.get();
        if (economy == null) return;
        for (SignShop shop : shops.signs()) {
            if (!shop.admin()) economy.nameHint(shop.owner(), shop.ownerName());
        }
        try {
            store.getAll("chest_shops").values().forEach(old -> {
                if (!old.has("ownerUUID") || !old.has("ownerName") || SignShop.ADMIN_NAME.equals(old.get("ownerName").getAsString())) return;
                try {
                    economy.nameHint(java.util.UUID.fromString(old.get("ownerUUID").getAsString()), old.get("ownerName").getAsString());
                } catch (RuntimeException e) {
                    // An old record without a usable owner names nobody.
                }
            });
        } catch (RuntimeException e) {
            LOGGER.debug("Could not read the old shop records for owner names", e);
        }
    }

    /** @return false if the shops could not start; then no shop trades until the next start */
    public static synchronized boolean start(MinecraftServer server) {
        if (Shops.get() != null) return true;
        DataStore store = StorageManager.getInstance().getStore();
        ShopRecords newRecords = new ShopRecords(ResourceUtil.getDataPath("shops").resolve("records"), Clock.systemDefaultZone());
        try {
            ShopImport.run(store, ShopImport.LegacyFiles.in(ResourceUtil.getDataPath(""), ResourceUtil.getConfigPath("")), newRecords);
            Shops.Loaded loaded = Shops.read(store);
            reportUnreadable(loaded, newRecords);
            Shops shops = new Shops(store, loaded);
            records = newRecords;
            useSettings(loadSettings(settings));
            shops.onChestChange(chest -> ShopChestGuard.changed(server, chest));
            Shops.started(shops);
            ShopChestGuard.changedAll(server, shops);
            nameOwners(shops, store);
            newRecords.change("Shops started: " + shops.signCount() + " sign shops, " + shops.npcCount() + " NPC shops");
            LOGGER.info("Shops started: {} sign shops, {} NPC shops, price rules {}", shops.signCount(), shops.npcCount(),
                pricing.enabled() ? pricing.ruleCount() : "off");
            return true;
        } catch (IOException | RuntimeException e) {
            String why = "The shops could not start, so no shop trades until the next start, which tries again: " + e.getMessage();
            newRecords.change("NOTICE " + why);
            newRecords.close();
            LOGGER.error(why, e);
            Economy.adminNotice("Shops: " + why);
            return false;
        }
    }

    /** Saves everything. Call before the economy stops. */
    public static synchronized void stop(MinecraftServer server) {
        Shops shops = Shops.get();
        Shops.stopped();
        if (shops != null) {
            shops.close();
            ShopChestGuard.changedAll(server, shops);
        }
        ShopRecords r = records;
        records = null;
        if (r != null) {
            r.change("Shops stopped");
            r.close();
        }
    }

    /**
     * Reads config again and the shops from storage, off the server thread, then swaps them in on
     * it. If a shop changed meanwhile the read is done again, so no trade is forgotten.
     */
    static void reload(MinecraftServer server, Consumer<String> done) {
        Shops shops = Shops.get();
        if (shops == null) {
            done.accept("The shops are not running");
            return;
        }
        reloadSettings(server);
        Thread reader = new Thread(() -> {
            for (int attempt = 0; attempt < 5; attempt++) {
                shops.flush();
                long before = shops.version();
                Shops.Loaded loaded;
                try {
                    loaded = Shops.read(StorageManager.getInstance().getStore());
                } catch (StoreReadException e) {
                    LOGGER.error("Shop reload: the shops could not be read from storage; the shops in use stay as they are", e);
                    server.execute(() -> done.accept("The shops could not be read from storage, so the ones in use stay as they are: " + e.getMessage()));
                    return;
                }
                java.util.concurrent.CompletableFuture<Boolean> swapped = new java.util.concurrent.CompletableFuture<>();
                server.execute(() -> {
                    if (shops.version() != before) {
                        swapped.complete(false);
                        return;
                    }
                    shops.use(loaded);
                    ShopRecords r = records;
                    if (r != null) reportUnreadable(loaded, r);
                    ShopHolograms.cleanOrphans();
                    done.accept(null);
                    swapped.complete(true);
                });
                if (swapped.join()) return;
            }
            server.execute(() -> done.accept("Shops kept changing while reloading; try again"));
        }, "NeoEssentials-Shop-Reload");
        reader.setDaemon(true);
        reader.start();
    }

    /**
     * Reads shops.json again. For {@code /neoe reload} and {@code /chestshop reload}; server
     * thread. The shops themselves are not read again. If the file can't be used, the settings in
     * use stay.
     *
     * @return a line for the operator
     */
    public static synchronized String reloadSettings(MinecraftServer server) {
        boolean before = protectChests;
        useSettings(loadSettings(settings));
        if (before != protectChests) {
            Shops shops = Shops.get();
            if (shops != null) ShopChestGuard.changedAll(server, shops);
        }
        return "Shop settings reloaded: price rules " + (pricing.enabled() ? pricing.ruleCount() : "off")
            + ", storage protected from automation " + protectChests;
    }

    private static void useSettings(ShopSettings s) {
        settings = s;
        pricing = s.priceRules();
        protectChests = s.protectChestsFromAutomation();
    }

    /**
     * Reads shops.json, making it from the old {@code shop} section of the main config the first
     * time. Once the file holds the settings, the old section is removed and an old price export
     * in the config folder is moved to the new place, so nothing is in two places.
     *
     * @param inUse kept if the file can't be used
     */
    private static ShopSettings loadSettings(ShopSettings inUse) {
        ShopSettings s;
        try {
            s = ShopSettings.loadOrCreate(SETTINGS, MovedSettings.read("shop"));
        } catch (IOException | RuntimeException e) {
            LOGGER.error("shops.json can't be used, so the shop settings in use stay: {}. Fix it and run /chestshop reload", e.getMessage());
            return inUse;
        }
        MovedSettings.remove("shop");
        moveOldCsv(s);
        return s;
    }

    /** Moves {@code config/neoessentials/shop_prices.csv} to the default place, once, if nothing is there yet. */
    private static void moveOldCsv(ShopSettings s) {
        Path target = Paths.get(s.csvFile());
        if (!ShopSettings.DEFAULT_CSV_FILE.equals(s.csvFile()) || !java.nio.file.Files.isRegularFile(OLD_CSV)
                || java.nio.file.Files.exists(target)) return;
        try {
            if (target.getParent() != null) java.nio.file.Files.createDirectories(target.getParent());
            java.nio.file.Files.move(OLD_CSV, target);
            LOGGER.info("Moved the shop price export from {} to {}", OLD_CSV, target);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not move the shop price export from {} to {}: {}", OLD_CSV, target, e.getMessage());
        }
    }

    private static void reportUnreadable(Shops.Loaded loaded, ShopRecords r) {
        for (String problem : loaded.problems()) {
            LOGGER.error("A shop record can't be read and is left in storage as it is: {}", problem);
            r.change("Unreadable shop record, left in storage as it is: " + problem);
        }
    }

    static ShopRecords records() { return records; }
    static Pricing pricing() { return pricing; }

    /** Something an admin should look at: the log, the shop records and the bank's admin log. */
    static void notice(String text) {
        LOGGER.warn(text);
        ShopRecords r = records;
        if (r != null) r.change("NOTICE " + text);
        Economy.adminNotice("Shops: " + text);
    }

    static void trade(String line) {
        ShopRecords r = records;
        if (r != null) r.trade(line);
    }

    static void change(String line) {
        ShopRecords r = records;
        if (r != null) r.change(line);
    }

    public static void onPlayerQuit(UUID player) {
        CONFIRMATIONS.forget(player);
        SignEvents.forget(player);
        ShopPrompts.forget(player);
    }

    // Settings from shops.json.

    static BigDecimal confirmAbove() { return settings.confirmAbove(); }

    static int maxShopsPerPlayer() { return settings.maxShopsPerPlayer(); }

    /** Whether hoppers and pipes are kept away from shop chests ({@link ShopChestGuard}). */
    static boolean protectChests() { return protectChests; }

    static int stockLowThreshold() { return settings.stockLowThreshold(); }

    static Path csvPath() { return Paths.get(settings.csvFile()); }
}
