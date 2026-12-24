package dev.lollipop.syfex;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * config/lollipop.json — единственный файл настроек всех модов LolliPop.
 * Пишет его лаунчер, моды только читают (и могут переписать одно поле).
 */
public final class LolliConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static Path file;
    private static JsonObject root = new JsonObject();

    private LolliConfig() {}

    public static synchronized void load(Path gameDir) {
        file = gameDir.resolve("config").resolve("lollipop.json");
        try {
            if (Files.exists(file)) {
                String txt = Files.readString(file, StandardCharsets.UTF_8);
                if (!txt.isBlank()) {
                    root = JsonParser.parseString(txt).getAsJsonObject();
                }
            }
        } catch (Exception e) {
            SyfexClient.LOG.warn("lollipop.json не прочитан: {}", e.toString());
            root = new JsonObject();
        }
    }

    public static synchronized boolean enabled(String modId, boolean def) {
        try {
            JsonObject mods = mods();
            if (mods.has(modId) && mods.get(modId).isJsonObject()) {
                JsonObject m = mods.getAsJsonObject(modId);
                if (m.has("enabled")) return m.get("enabled").getAsBoolean();
            }
        } catch (Exception ignored) {
        }
        return def;
    }

    /** тариф: free / pro / lollipop — ставит лаунчер по подписке */
    public static synchronized String tier() {
        try {
            if (root.has("tier")) return root.get("tier").getAsString();
        } catch (Exception ignored) {
        }
        return "free";
    }

    /** сколько косметических элементов показывать: 5 / 15 / 25 */
    public static synchronized int cosmeticLimit(int fallback) {
        try {
            JsonObject c = root.has("cosmetics") && root.get("cosmetics").isJsonObject()
                    ? root.getAsJsonObject("cosmetics") : null;
            if (c != null && c.has("limit")) return c.get("limit").getAsInt();
        } catch (Exception ignored) {
        }
        return fallback;
    }

    /** клавиша по умолчанию: settings.keys.<name> */
    public static synchronized String key(String name, String def) {
        try {
            if (root.has("keys") && root.getAsJsonObject("keys").has(name)) {
                return root.getAsJsonObject("keys").get(name).getAsString();
            }
        } catch (Exception ignored) {
        }
        return def;
    }

    public static synchronized JsonObject mods() {
        if (!root.has("mods") || !root.get("mods").isJsonObject()) root.add("mods", new JsonObject());
        return root.getAsJsonObject("mods");
    }

    public static synchronized void setEnabled(String modId, boolean on) {
        JsonObject m = mods();
        JsonObject one = m.has(modId) && m.get(modId).isJsonObject() ? m.getAsJsonObject(modId) : new JsonObject();
        one.addProperty("enabled", on);
        m.add(modId, one);
        save();
    }

    /** снимок для моста: id → включён */
    public static synchronized Map<String, Boolean> snapshot() {
        Map<String, Boolean> out = new LinkedHashMap<>();
        JsonObject m = mods();
        for (String k : m.keySet()) {
            try {
                JsonObject o = m.getAsJsonObject(k);
                out.put(k, !o.has("enabled") || o.get("enabled").getAsBoolean());
            } catch (Exception e) {
                out.put(k, true);
            }
        }
        return out;
    }

    public static synchronized void save() {
        if (file == null) return;
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(root), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException e) {
            SyfexClient.LOG.warn("lollipop.json не записан: {}", e.toString());
        }
    }
}
