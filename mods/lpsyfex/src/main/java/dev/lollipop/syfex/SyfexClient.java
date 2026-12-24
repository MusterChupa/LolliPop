package dev.lollipop.syfex;

import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ServerInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Map;

/**
 * LPSyfex — ядро-мост. Поднимает ws://127.0.0.1:7733 на время запуска игры,
 * держит config/lollipop.json, сообщает лаунчеру состояние игры и принимает
 * команды вкл/выкл модулей. Остальные моды LolliPop спрашивают его про тариф
 * и настройки вместо собственного разбора файлов.
 */
public class SyfexClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("LPSyfex");
    public static final String VERSION = "1.0.0";

    private static boolean inGame = false;
    private static String serverAddr = "";
    private static int tick = 0;
    private static String lastTier = "";

    @Override
    public void onInitializeClient() {
        Path gameDir = FabricLoader.getInstance().getGameDir();
        LolliConfig.load(gameDir);

        String token = System.getProperty("lollipop.token", "");
        int port;
        try {
            port = Integer.parseInt(System.getProperty("lollipop.port", "" + Bridge.DEFAULT_PORT));
        } catch (NumberFormatException e) {
            port = Bridge.DEFAULT_PORT;
        }
        lastTier = LolliConfig.tier();
        Bridge.start(port, token);
        LOG.info("LPSyfex {} · тариф {} · игра {} · мост {}",
                VERSION, lastTier, gameDir, Bridge.running() ? "ws://127.0.0.1:" + Bridge.port() : "нет");

        Bridge.onCommand(cmd -> {
            String t = cmd.has("t") ? cmd.get("t").getAsString() : "";
            if (t.equals("reload")) {
                LolliConfig.load(gameDir);
                lastTier = LolliConfig.tier();
                Bridge.emit("reload", null);
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            inGame = true;
            ServerInfo si = client.getCurrentServerEntry();
            serverAddr = si == null ? "одиночная игра" : si.address;
            JsonObject d = new JsonObject();
            d.addProperty("server", serverAddr);
            Bridge.emit("joined", d);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            inGame = false;
            serverAddr = "";
            Bridge.emit("left", null);
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (++tick % 1200 != 0) return;               // раз в минуту
            String nowTier = LolliConfig.tier();
            if (!nowTier.equals(lastTier)) {              // подписку поменяли на ходу
                lastTier = nowTier;
                JsonObject d = new JsonObject();
                d.addProperty("tier", nowTier);
                Bridge.emit("tier", d);
            }
            JsonObject st = gameState();
            st.addProperty("t", "presence");
            Bridge.emit("presence", st);
        });
    }

    /** состояние для лаунчера: в игре или нет, где, кто */
    public static JsonObject gameState() {
        JsonObject o = new JsonObject();
        o.addProperty("in_game", inGame);
        o.addProperty("server", inGame ? serverAddr : "");
        o.addProperty("bridge", Bridge.running());
        o.addProperty("port", Bridge.port());
        o.addProperty("tier", LolliConfig.tier());
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            o.addProperty("player", mc.getSession() != null ? mc.getSession().getUsername() : "");
            o.addProperty("version", mc.getGameVersion());
        } catch (Exception ignored) {
        }
        return o;
    }

    /** лаунчер переключил модуль — модули читают это сами через isOn */
    public static void applyToggle(String mod, boolean on) {
        LOG.info("модуль {} → {}", mod, on ? "вкл" : "выкл");
    }

    public static boolean isOn(String mod, boolean def) {
        return LolliConfig.enabled(mod, def);
    }

    public static Map<String, Boolean> modules() {
        return LolliConfig.snapshot();
    }

    public static String tier() {
        return LolliConfig.tier();
    }

    public static boolean tierAtLeast(String needed) {
        int mine = rank(LolliConfig.tier());
        return mine >= rank(needed);
    }

    private static int rank(String t) {
        return switch (t == null ? "free" : t) {
            case "lollipop" -> 3;
            case "pro" -> 2;
            default -> 1;
        };
    }
}
