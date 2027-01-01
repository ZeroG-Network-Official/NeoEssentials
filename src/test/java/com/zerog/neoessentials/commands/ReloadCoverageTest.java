package com.zerog.neoessentials.commands;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code /neoe reload} covers the economy files the owner guides tell owners to reload with it:
 * bank.json, shops.json, crates.json and the kit costs. The reload runs inside
 * a live server, so this reads the command's source, as {@code ShippedEconomyFilesTest} does.
 */
class ReloadCoverageTest {
    private static final Path SOURCES = Path.of("src/main/java/com/zerog/neoessentials");

    private static String reloadMethod() throws IOException {
        String source = Files.readString(SOURCES.resolve("commands/ModRootCommand.java"));
        int start = source.indexOf("private static int reloadConfiguration(");
        int end = source.indexOf("private static int validateConfiguration(");
        assertTrue(start >= 0 && end > start, "reloadConfiguration was not found");
        return source.substring(start, end);
    }

    @Test void neoeReloadReadsCratesJsonAgain() throws IOException {
        assertTrue(reloadMethod().contains("crates.Crates.get()"), "/neoe reload asks the running crates");
        assertTrue(reloadMethod().contains("crates.reload("), "/neoe reload reads crates.json again");
        String crateCommand = Files.readString(SOURCES.resolve("crates/commands/CrateCommands.java"));
        assertTrue(crateCommand.contains("crates.reload(by(source))"), "/crate admin reload does the same");
    }

    @Test void neoeReloadReadsShopsJsonAgain() throws IOException {
        assertTrue(reloadMethod().contains("ShopLifecycle.reloadSettings("), "shops.json");
        String lifecycle = Files.readString(SOURCES.resolve("shop/ShopLifecycle.java"));
        int start = lifecycle.indexOf("public static synchronized String reloadSettings(");
        assertTrue(start >= 0);
        String body = lifecycle.substring(start, lifecycle.indexOf("private static void useSettings(", start));
        assertTrue(body.contains("useSettings(loadSettings("), "every shop setting comes from the file read again");
        // Every shop setting is read through the one ShopSettings field that reload replaces.
        assertFalse(lifecycle.contains("private static volatile int "), "a new cached number setting belongs in ShopSettings");
    }

    @Test void neoeReloadCoversTheEconomyAndKits() throws IOException {
        String method = reloadMethod();
        assertTrue(method.contains("EconomyLifecycle.reload("), "bank.json");
        assertTrue(method.contains("ConfigManager.loadAll()"), "clears the cache the kit costs are read from");
        assertTrue(method.contains("KitManager.getInstance().reload()"), "the kits themselves");
        assertTrue(method.indexOf("ConfigManager.loadAll()") < method.indexOf("crates.reload("),
            "the cache is cleared before crates.json is read");
    }
}
