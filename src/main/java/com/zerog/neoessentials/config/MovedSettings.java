package com.zerog.neoessentials.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.zerog.neoessentials.util.ResourceUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Settings that moved out of the main config into a feature's own file, such as the shop
 * settings that are now in {@code shops.json}. A feature reads its old values here once, writes
 * them into its own file, and only then removes them here, so a setting is never in two places
 * and never lost.
 *
 * <p>Works for both config layouts: one {@code config.json}, or split files after
 * {@code /neoe config split} (then the old values are read from the split file the section was
 * in, and removed from that file and from the {@code config.json} a split server still keeps).
 * A file is only rewritten when it really holds a moved setting. Like every config write, the
 * rewrite does not keep comments.
 */
public final class MovedSettings {
    private static final Logger LOGGER = LoggerFactory.getLogger(MovedSettings.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** The split file each moved section was in before it moved. */
    private static final Map<String, String> SPLIT_FILE = Map.of(
        "economy", "main.json",
        "shop", "items.json",
        "crateSettings", "items.json");

    private MovedSettings() {}

    /**
     * The old section as the server used it, or null if there is none (a new server, or already
     * moved). A file that can't be read counts as no old values; its own loader reports it.
     */
    public static JsonObject read(String section) {
        JsonObject root = object(activeFile(section));
        if (root == null || !root.has(section) || !root.get(section).isJsonObject()) return null;
        return root.getAsJsonObject(section).deepCopy();
    }

    /**
     * Removes moved settings from every file that still holds them. Call only after the
     * feature's own file holds their values. Never throws; a file that can't be written is
     * logged and keeps the old keys, which are then simply ignored.
     *
     * @param keys the keys to remove from the section; none means the whole section
     * @return the names of the files that were changed
     */
    public static List<String> remove(String section, String... keys) {
        List<Path> files = new ArrayList<>();
        files.add(ResourceUtil.getConfigPath(ConfigManager.MAIN_CONFIG));
        String split = SPLIT_FILE.get(section);
        if (split != null) files.add(ResourceUtil.getConfigPath(split));
        List<String> changed = new ArrayList<>();
        for (Path file : files) {
            JsonObject root = object(file);
            if (root == null || !removeFrom(root, section, keys)) continue;
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try {
                Files.writeString(temp, GSON.toJson(root));
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                changed.add(file.getFileName().toString());
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Could not remove the moved settings {} from {}; they stay there and are ignored: {}",
                    describe(section, keys), file.getFileName(), e.getMessage());
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // Only a leftover temporary file.
                }
            }
        }
        if (!changed.isEmpty()) {
            ConfigManager.getInstance().clearCache();
            LOGGER.info("Removed the moved settings {} from {}", describe(section, keys), String.join(" and ", changed));
        }
        return changed;
    }

    /**
     * Removes the keys (or, with none, the whole section) from the root object.
     *
     * @return true if anything was removed
     */
    static boolean removeFrom(JsonObject root, String section, String... keys) {
        JsonElement value = root.get(section);
        if (value == null) return false;
        if (keys.length == 0) {
            root.remove(section);
            return true;
        }
        if (!value.isJsonObject()) return false;
        JsonObject object = value.getAsJsonObject();
        boolean removed = false;
        for (String key : keys) removed |= object.remove(key) != null;
        return removed;
    }

    /** Where the server reads the section from today. */
    private static Path activeFile(String section) {
        String split = SPLIT_FILE.get(section);
        if (split != null && ConfigSplitter.isSplittingEnabled()) return ResourceUtil.getConfigPath(split);
        return ResourceUtil.getConfigPath(ConfigManager.MAIN_CONFIG);
    }

    /** The file as a JSON object, comments allowed, or null if it is missing or unreadable. */
    private static JsonObject object(Path file) {
        if (!Files.isRegularFile(file)) return null;
        try {
            JsonReader reader = new JsonReader(new StringReader(Files.readString(file)));
            reader.setLenient(true);
            JsonElement element = JsonParser.parseReader(reader);
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String describe(String section, String... keys) {
        if (keys.length == 0) return "'" + section + "'";
        List<String> names = new ArrayList<>();
        for (String key : keys) names.add(section + "." + key);
        return String.join(", ", names);
    }
}
