package dev.lollipop.syfex;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Мост с лаунчером: ws://127.0.0.1:7733 — только петлевой адрес, только с токеном запуска.
 * Токен лаунчер передаёт аргументом -Dlollipop.token=..., порт — -Dlollipop.port=7733.
 * Протокол — JSON-строки, свой минимальный WebSocket (без внешних зависимостей).
 */
public final class Bridge {
    public static final int DEFAULT_PORT = 7733;
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final Gson GSON = new Gson();

    private static ServerSocket server;
    private static Thread acceptThread;
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final List<Conn> CONNS = new CopyOnWriteArrayList<>();
    private static String token = "";
    private static Consumer<JsonObject> handler;

    private Bridge() {}

    public static String token() {
        return token;
    }

    public static int port() {
        return server == null ? 0 : server.getLocalPort();
    }

    /** обработчик входящих команд от лаунчера (кроме служебных) */
    public static void onCommand(Consumer<JsonObject> h) {
        handler = h;
    }

    public static synchronized void start(int wantedPort, String launchToken) {
        stop();
        token = launchToken == null ? "" : launchToken;
        for (int p = wantedPort; p < wantedPort + 12; p++) {
            try {
                ServerSocket s = new ServerSocket(p, 8, InetAddress.getByName("127.0.0.1"));
                s.setReuseAddress(true);
                server = s;
                break;
            } catch (IOException e) {
                SyfexClient.LOG.warn("порт {} занят: {}", p, e.getMessage());
            }
        }
        if (server == null) {
            SyfexClient.LOG.error("мост не поднялся: свободного порта нет");
            return;
        }
        RUNNING.set(true);
        acceptThread = new Thread(Bridge::acceptLoop, "LPSyfex-bridge");
        acceptThread.setDaemon(true);
        acceptThread.start();
        SyfexClient.LOG.info("мост слушает ws://127.0.0.1:{}", server.getLocalPort());
    }

    public static synchronized void stop() {
        RUNNING.set(false);
        for (Conn c : CONNS) c.close();
        CONNS.clear();
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        server = null;
        acceptThread = null;
    }

    public static boolean running() {
        return RUNNING.get();
    }

    public static int clients() {
        return CONNS.size();
    }

    /** отправить событие в лаунчер (например, «игрок зашёл на сервер») */
    public static void emit(String name, JsonObject data) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "event");
        o.addProperty("name", name);
        if (data != null) o.add("data", data);
        String txt = GSON.toJson(o);
        for (Conn c : CONNS) c.send(txt);
    }

    private static void acceptLoop() {
        while (RUNNING.get() && server != null && !server.isClosed()) {
            try {
                Socket s = server.accept();
                s.setTcpNoDelay(true);
                Conn c = new Conn(s);
                Thread t = new Thread(c, "LPSyfex-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (RUNNING.get()) SyfexClient.LOG.warn("accept: {}", e.getMessage());
            }
        }
    }

    /* ───────────────────────── одно соединение ───────────────────────── */
    private static final class Conn implements Runnable {
        private final Socket sock;
        private InputStream in;
        private OutputStream out;
        private volatile boolean authed = false;
        private volatile boolean alive = true;

        Conn(Socket s) {
            this.sock = s;
        }

        @Override
        public void run() {
            try {
                in = sock.getInputStream();
                out = sock.getOutputStream();
                if (!handshake()) {
                    close();
                    return;
                }
                CONNS.add(this);
                while (alive && RUNNING.get()) {
                    String msg = readFrame();
                    if (msg == null) break;
                    handle(msg);
                }
            } catch (Exception e) {
                SyfexClient.LOG.debug("соединение закрыто: {}", e.toString());
            } finally {
                CONNS.remove(this);
                close();
            }
        }

        private boolean handshake() throws IOException {
            String req = readHeaders();
            if (req == null) return false;
            String key = null;
            for (String line : req.split("\r\n")) {
                int i = line.indexOf(':');
                if (i > 0 && line.substring(0, i).trim().equalsIgnoreCase("Sec-WebSocket-Key")) {
                    key = line.substring(i + 1).trim();
                }
            }
            if (key == null) {
                out.write(("HTTP/1.1 400 Bad Request\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                return false;
            }
            String accept;
            try {
                MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
                accept = Base64.getEncoder().encodeToString(
                        sha1.digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII)));
            } catch (Exception e) {
                return false;
            }
            String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n"
                    + "X-LolliPop-Bridge: lpsyfex\r\n\r\n";
            out.write(resp.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return true;
        }

        private String readHeaders() throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != -1) {
                buf.write(b);
                byte[] a = buf.toByteArray();
                int n = a.length;
                if (n >= 4 && a[n - 4] == '\r' && a[n - 3] == '\n' && a[n - 2] == '\r' && a[n - 1] == '\n') break;
                if (n > 8192) return null;
            }
            return buf.toString(StandardCharsets.US_ASCII);
        }

        private void handle(String raw) {
            JsonObject o;
            try {
                o = JsonParser.parseString(raw).getAsJsonObject();
            } catch (Exception e) {
                sendError("кривой json");
                return;
            }
            String t = o.has("t") ? o.get("t").getAsString() : "";
            if (!authed) {
                String got = o.has("token") ? o.get("token").getAsString() : "";
                if (t.equals("hello") && (token.isEmpty() || token.equals(got))) {
                    authed = true;
                    JsonObject a = new JsonObject();
                    a.addProperty("t", "hello");
                    a.addProperty("ok", true);
                    a.addProperty("mod", "lpsyfex");
                    a.addProperty("ver", SyfexClient.VERSION);
                    a.addProperty("port", port());
                    a.addProperty("tier", LolliConfig.tier());
                    JsonObject mods = new JsonObject();
                    for (Map.Entry<String, Boolean> e : LolliConfig.snapshot().entrySet()) {
                        mods.addProperty(e.getKey(), e.getValue());
                    }
                    a.add("mods", mods);
                    a.add("game", SyfexClient.gameState());
                    send(GSON.toJson(a));
                } else {
                    sendError("токен не принят");
                    close();
                }
                return;
            }
            switch (t) {
                case "ping" -> {
                    JsonObject p = new JsonObject();
                    p.addProperty("t", "pong");
                    p.add("game", SyfexClient.gameState());
                    send(GSON.toJson(p));
                }
                case "set" -> {
                    String mod = o.has("mod") ? o.get("mod").getAsString() : "";
                    boolean on = !o.has("on") || o.get("on").getAsBoolean();
                    if (!mod.isEmpty()) {
                        LolliConfig.setEnabled(mod, on);
                        SyfexClient.applyToggle(mod, on);
                    }
                    JsonObject ack = new JsonObject();
                    ack.addProperty("t", "set");
                    ack.addProperty("ok", !mod.isEmpty());
                    ack.addProperty("mod", mod);
                    ack.addProperty("on", on);
                    send(GSON.toJson(ack));
                    emit("mods", null);
                }
                default -> {
                    if (handler != null) handler.accept(o);
                    else sendError("неизвестная команда: " + t);
                }
            }
        }

        private void sendError(String text) {
            JsonObject e = new JsonObject();
            e.addProperty("t", "error");
            e.addProperty("error", text);
            send(GSON.toJson(e));
        }

        void send(String text) {
            if (!alive) return;
            try {
                byte[] payload = text.getBytes(StandardCharsets.UTF_8);
                ByteArrayOutputStream f = new ByteArrayOutputStream();
                f.write(0x81);                             // FIN + текстовый фрейм
                int len = payload.length;
                if (len < 126) {
                    f.write(len);
                } else if (len < 65536) {
                    f.write(126);
                    f.write((len >> 8) & 0xFF);
                    f.write(len & 0xFF);
                } else {
                    f.write(127);
                    for (int i = 7; i >= 0; i--) f.write((int) ((long) len >> (8 * i)) & 0xFF);
                }
                f.write(payload);
                synchronized (this) {
                    out.write(f.toByteArray());
                    out.flush();
                }
            } catch (IOException e) {
                close();
            }
        }

        private String readFrame() throws IOException {
            int b0 = in.read();
            if (b0 == -1) return null;
            int b1 = in.read();
            if (b1 == -1) return null;
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;
            if (len == 126) {
                len = ((long) in.read() << 8) | in.read();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | in.read();
            }
            if (len > 1_048_576) {
                close();
                return null;
            }
            byte[] mask = new byte[4];
            if (masked) {
                int r = in.read(mask, 0, 4);
                if (r < 4) return null;
            }
            byte[] data = new byte[(int) len];
            int read = 0;
            while (read < len) {
                int r = in.read(data, read, (int) len - read);
                if (r < 0) return null;
                read += r;
            }
            if (masked) for (int i = 0; i < data.length; i++) data[i] ^= mask[i % 4];
            switch (opcode) {
                case 0x8 -> {
                    close();
                    return null;
                }
                case 0x9 -> {                              // ping → pong
                    send("\"pong\"");
                    return readFrame();
                }
                case 0xA -> {
                    return readFrame();
                }
                case 0x1, 0x2 -> {
                    return new String(data, StandardCharsets.UTF_8);
                }
                default -> {
                    return readFrame();
                }
            }
        }

        void close() {
            alive = false;
            try {
                if (sock != null && !sock.isClosed()) sock.close();
            } catch (IOException ignored) {
            }
        }
    }
}
