package dev.materialspeed.app;

import android.content.res.AssetManager;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class SpeedHttpServer {
    public static final class BindOption {
        public final String ip;
        public final String label;
        public final boolean isAll;
        public BindOption(String ip, String label, boolean isAll) {
            this.ip = ip; this.label = label; this.isAll = isAll;
        }
    }

    public static final class TestRecord {
        public final String time;
        public final String ip;
        public final double dl, ul, ping, jitter;
        public TestRecord(String time, String ip, double dl, double ul, double ping, double jitter) {
            this.time = time; this.ip = ip; this.dl = dl; this.ul = ul; this.ping = ping; this.jitter = jitter;
        }
    }

    public static final class ServerConfig {
        public volatile String palette = "violet";
        public volatile String pageTitle = "MaterialSpeed";
        public volatile String serverBadge = "";
        public volatile String defaultUnit = "mbps";
        public volatile int streams = 8;
        public volatile int duration = 10;
        public volatile int dlChunkMb = 32;
    }

    private static final int RAND_SIZE = 2 * 1024 * 1024;
    private static final int IO_CHUNK = 256 * 1024;
    private static final long MAX_DL = 1024L * 1024 * 1024;

    private final byte[] randBuf = new byte[RAND_SIZE];
    private final byte[] indexHtml, stylesCss, appJs, faviconSvg;
    private final String deviceName;
    private final ExecutorService pool = Executors.newCachedThreadPool();

    public final ServerConfig config = new ServerConfig();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong totalTx = new AtomicLong(0);
    private final AtomicLong totalRx = new AtomicLong(0);
    private final AtomicInteger activeConns = new AtomicInteger(0);
    private final List<TestRecord> recentTests = new ArrayList<>();

    private volatile ServerSocket serverSocket;
    private volatile String bindIp = "0.0.0.0";
    private volatile int port = 8989;
    private volatile Runnable onResultListener;

    public SpeedHttpServer(AssetManager assets) {
        String model = Build.MODEL != null ? Build.MODEL : "Android";
        this.deviceName = model;

        long x = 0x9E3779B97F4A7C15L ^ System.nanoTime();
        for (int i = 0; i < RAND_SIZE; i += 8) {
            x ^= (x >>> 12);
            x ^= (x << 25);
            x ^= (x >>> 27);
            long v = x * 0x2545F4914F6CDD1DL;
            for (int b = 0; b < 8; b++) randBuf[i + b] = (byte) (v >>> (b * 8));
        }

        indexHtml  = loadAsset(assets, "web/index.html");
        stylesCss  = loadAsset(assets, "web/styles.css");
        appJs      = loadAsset(assets, "web/app.js");
        faviconSvg = loadAsset(assets, "web/favicon.svg");
    }

    public void setOnResultListener(Runnable r) { this.onResultListener = r; }
    public boolean isRunning() { return running.get(); }
    public String getBindIp() { return bindIp; }
    public int getPort() { return port; }
    public long getTotalTx() { return totalTx.get(); }
    public long getTotalRx() { return totalRx.get(); }
    public int getActiveConns() { return activeConns.get(); }

    public synchronized List<TestRecord> getRecentTests() {
        return new ArrayList<>(recentTests);
    }

    public synchronized void clearRecentTests() {
        recentTests.clear();
    }

    private synchronized void addTestRecord(TestRecord r) {
        recentTests.add(0, r);
        if (recentTests.size() > 30) recentTests.remove(recentTests.size() - 1);
    }

    private static byte[] loadAsset(AssetManager assets, String path) {
        try (InputStream is = assets.open(path); ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            return os.toByteArray();
        } catch (IOException e) {
            return ("Missing asset: " + path).getBytes(StandardCharsets.UTF_8);
        }
    }

    public static List<BindOption> getBindOptions() {
        List<BindOption> list = new ArrayList<>();
        list.add(new BindOption("0.0.0.0", "0.0.0.0  \u00B7  All interfaces", true));
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
            while (nics != null && nics.hasMoreElements()) {
                NetworkInterface nic = nics.nextElement();
                if (!nic.isUp() || nic.isLoopback()) continue;
                Enumeration<InetAddress> addrs = nic.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address)) continue;
                    String ip = a.getHostAddress();
                    if (ip == null || ip.startsWith("169.254.") || !seen.add(ip)) continue;
                    list.add(new BindOption(ip, ip + "  \u00B7  " + nic.getName(), false));
                }
            }
        } catch (Exception ignored) {}
        list.add(new BindOption("127.0.0.1", "127.0.0.1  \u00B7  Loopback only", false));
        return list;
    }

    public static List<String> getReachableUrls(String bindIp, int port) {
        List<String> urls = new ArrayList<>();
        if (bindIp == null || bindIp.isEmpty() || "0.0.0.0".equals(bindIp)) {
            for (BindOption o : getBindOptions()) {
                if (!o.isAll && !"127.0.0.1".equals(o.ip)) {
                    urls.add("http://" + o.ip + ":" + port);
                }
            }
            urls.add("http://127.0.0.1:" + port);
        } else {
            urls.add("http://" + bindIp + ":" + port);
        }
        return urls;
    }

    public synchronized void start(String bind, int listenPort) throws IOException {
        stop();
        boolean wantAll = (bind == null || bind.isEmpty() || "0.0.0.0".equals(bind) || "::".equals(bind));
        ServerSocket ss = null;
        if (wantAll) {
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(InetAddress.getByName("::"), listenPort), 128);
            } catch (Exception e) {
                try { if (ss != null) ss.close(); } catch (IOException ignored) {}
                ss = null;
            }
        }
        if (ss == null) {
            InetAddress addr = wantAll ? InetAddress.getByName("0.0.0.0") : InetAddress.getByName(bind);
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(addr, listenPort), 128);
        }
        final ServerSocket activeSs = ss;
        this.serverSocket = activeSs;
        this.bindIp = wantAll ? "0.0.0.0" : bind;
        this.port = listenPort;
        running.set(true);

        pool.execute(() -> acceptLoop(activeSs));
    }

    public synchronized void stop() {
        running.set(false);
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) {}
        }
    }

    private void acceptLoop(ServerSocket ss) {
        while (running.get() && !ss.isClosed()) {
            try {
                Socket client = ss.accept();
                pool.execute(() -> handleClient(client));
            } catch (IOException e) {
                if (!running.get()) break;
            }
        }
    }

    private void handleClient(Socket sock) {
        activeConns.incrementAndGet();
        try {
            sock.setTcpNoDelay(true);
            sock.setSendBufferSize(256 * 1024);
            sock.setReceiveBufferSize(256 * 1024);
            sock.setSoTimeout(15000);
            String remoteIp = sock.getInetAddress() != null ? sock.getInetAddress().getHostAddress() : "unknown";

            InputStream in = sock.getInputStream();
            OutputStream out = sock.getOutputStream();

            byte[] hbuf = new byte[16384];
            byte[] dbuf = null;
            int hoff = 0, hlen = 0;

            while (running.get() && !sock.isClosed()) {
                int hend = -1;
                while (hend < 0) {
                    hend = findHeaderEnd(hbuf, hoff, hlen);
                    if (hend >= 0) break;
                    if (hoff > 0) {
                        System.arraycopy(hbuf, hoff, hbuf, 0, hlen);
                        hoff = 0;
                    }
                    if (hlen >= hbuf.length) return;
                    int n = in.read(hbuf, hlen, hbuf.length - hlen);
                    if (n <= 0) return;
                    hlen += n;
                }

                int reqHdrBytes = (hend - hoff) + 4;
                String headerText = new String(hbuf, hoff, hend - hoff, StandardCharsets.ISO_8859_1);
                hoff += reqHdrBytes;
                hlen -= reqHdrBytes;

                String[] lines = headerText.split("\r\n");
                if (lines.length == 0) return;
                String[] parts = lines[0].split(" ");
                if (parts.length < 2) return;

                String method = parts[0].toUpperCase(Locale.US);
                boolean isHead = "HEAD".equals(method);
                String rawUrl = parts[1];
                int schemeIdx = rawUrl.indexOf("://");
                if (schemeIdx > 0) {
                    int slashIdx = rawUrl.indexOf('/', schemeIdx + 3);
                    rawUrl = slashIdx >= 0 ? rawUrl.substring(slashIdx) : "/";
                }
                String path = rawUrl, query = "";
                int qi = rawUrl.indexOf('?');
                if (qi >= 0) { path = rawUrl.substring(0, qi); query = rawUrl.substring(qi + 1); }

                long contentLen = 0;
                boolean chunked = false, expect100 = false;
                boolean keepAlive = !(parts.length >= 3 && parts[2].toUpperCase(Locale.US).startsWith("HTTP/1.0"));
                String realIp = remoteIp;
                if (realIp.startsWith("::ffff:")) realIp = realIp.substring(7);
                boolean hasCfIp = false, hasRealIp = false;
                for (int i = 1; i < lines.length; i++) {
                    int c = lines[i].indexOf(':');
                    if (c <= 0) continue;
                    String k = lines[i].substring(0, c).trim().toLowerCase(Locale.US);
                    String v = lines[i].substring(c + 1).trim();
                    if ("content-length".equals(k)) {
                        try { contentLen = Long.parseLong(v); } catch (Exception ignored) {}
                    } else if ("transfer-encoding".equals(k) && v.toLowerCase(Locale.US).contains("chunked")) {
                        chunked = true;
                    } else if ("expect".equals(k) && v.toLowerCase(Locale.US).contains("100-continue")) {
                        expect100 = true;
                    } else if ("connection".equals(k)) {
                        String vl = v.toLowerCase(Locale.US);
                        if (vl.contains("close")) keepAlive = false;
                        else if (vl.contains("keep-alive")) keepAlive = true;
                    } else if ("cf-connecting-ip".equals(k) && !v.isEmpty()) {
                        realIp = v; hasCfIp = true;
                    } else if (!hasCfIp && "x-real-ip".equals(k) && !v.isEmpty()) {
                        realIp = v; hasRealIp = true;
                    } else if (!hasCfIp && !hasRealIp && "x-forwarded-for".equals(k) && !v.isEmpty()) {
                        int comma = v.indexOf(',');
                        realIp = (comma >= 0 ? v.substring(0, comma) : v).trim();
                    }
                }

                if ("OPTIONS".equals(method)) {
                    out.write(("HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\nAccess-Control-Allow-Headers: *\r\nContent-Length: 0\r\nConnection: keep-alive\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    continue;
                }

                if ("/api/ping".equals(path)) {
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\nok").getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    if (!keepAlive) return;
                    continue;
                }

                if ("/api/config".equals(path) || "/api/info".equals(path)) {
                    String title = (config.pageTitle == null || config.pageTitle.trim().isEmpty()) ? "MaterialSpeed" : config.pageTitle.trim();
                    String badge = (config.serverBadge == null || config.serverBadge.trim().isEmpty())
                        ? ("Android \u00B7 " + deviceName)
                        : config.serverBadge.trim();
                    String json = String.format(Locale.US,
                        "{\"name\":\"MaterialSpeed\",\"version\":\"1.0.4\",\"platform\":\"Android\",\"hostname\":\"%s\",\"bind\":\"%s\",\"port\":%d,\"palette\":\"%s\",\"title\":\"%s\",\"badge\":\"%s\",\"defaultUnit\":\"%s\",\"streams\":%d,\"duration\":%d,\"dlChunkMb\":%d}",
                        esc(deviceName), esc(bindIp), port, esc(config.palette), esc(title), esc(badge),
                        esc(config.defaultUnit), config.streams, config.duration, config.dlChunkMb);
                    sendSimple(out, 200, "OK", "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8), keepAlive);
                    if (!keepAlive) return;
                    continue;
                }

                if ("/api/result".equals(path) && "POST".equals(method)) {
                    int want = (int) Math.min(Math.max(0, contentLen), 4096);
                    byte[] body = new byte[want];
                    int got = 0;
                    if (hlen > 0 && want > 0) {
                        int take = Math.min(hlen, want);
                        System.arraycopy(hbuf, hoff, body, 0, take);
                        hoff += take; hlen -= take; got += take;
                    }
                    while (got < want) {
                        int n = in.read(body, got, want - got);
                        if (n <= 0) break;
                        got += n;
                    }
                    String form = new String(body, 0, got, StandardCharsets.UTF_8);
                    String nowStr = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
                    addTestRecord(new TestRecord(
                        nowStr, realIp,
                        parseDouble(form, "dl"), parseDouble(form, "ul"),
                        parseDouble(form, "ping"), parseDouble(form, "jitter")
                    ));
                    Runnable cb = onResultListener;
                    if (cb != null) cb.run();
                    sendSimple(out, 200, "OK", "application/json", "{\"ok\":true}".getBytes(StandardCharsets.ISO_8859_1), keepAlive);
                    if (!keepAlive) return;
                    continue;
                }

                if ("/api/download".equals(path)) {
                    long sz = parseLong(query, "size", 32L * 1024 * 1024);
                    if (sz < 1024) sz = 1024;
                    if (sz > MAX_DL) sz = MAX_DL;
                    String hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: " + sz +
                        "\r\nCache-Control: no-store, no-cache, must-revalidate, no-transform\r\nPragma: no-cache\r\nX-Accel-Buffering: no\r\nContent-Encoding: identity\r\nAccess-Control-Allow-Origin: *\r\nConnection: " +
                        (keepAlive ? "keep-alive" : "close") + "\r\n\r\n";
                    out.write(hdr.getBytes(StandardCharsets.ISO_8859_1));
                    if (isHead) { out.flush(); if (!keepAlive) return; continue; }
                    long rem = sz;
                    int off = 0;
                    while (rem > 0 && running.get()) {
                        int chunk = (int) Math.min(IO_CHUNK, rem);
                        if (off + chunk > RAND_SIZE) off = 0;
                        out.write(randBuf, off, chunk);
                        totalTx.addAndGet(chunk);
                        rem -= chunk;
                        off += chunk;
                    }
                    out.flush();
                    if (!keepAlive) return;
                    continue;
                }

                if ("/api/upload".equals(path) && "POST".equals(method)) {
                    if (expect100) {
                        out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                    }
                    if (dbuf == null) dbuf = new byte[IO_CHUNK];
                    long t0 = System.currentTimeMillis();
                    long received = 0;
                    if (chunked) {
                        int[] st = {hoff, hlen};
                        received = drainChunked(in, hbuf, st, dbuf);
                        hoff = st[0]; hlen = st[1];
                    } else {
                        if (hlen > 0 && contentLen > 0) {
                            int take = (int) Math.min(hlen, contentLen);
                            hoff += take; hlen -= take; received += take;
                            totalRx.addAndGet(take);
                        }
                        long rem = contentLen - received;
                        while (rem > 0 && running.get()) {
                            int want = (int) Math.min(dbuf.length, rem);
                            int n = in.read(dbuf, 0, want);
                            if (n <= 0) return;
                            received += n; rem -= n;
                            totalRx.addAndGet(n);
                        }
                    }
                    long dt = System.currentTimeMillis() - t0;
                    String resp = "{\"received\":" + received + ",\"elapsedMs\":" + dt + "}";
                    sendSimple(out, 200, "OK", "application/json", resp.getBytes(StandardCharsets.ISO_8859_1), keepAlive);
                    if (!keepAlive) return;
                    continue;
                }

                if ("/".equals(path) || "/index.html".equals(path)) {
                    sendSimple(out, 200, "OK", "text/html; charset=utf-8", indexHtml, keepAlive);
                } else if ("/styles.css".equals(path)) {
                    sendSimple(out, 200, "OK", "text/css; charset=utf-8", stylesCss, keepAlive);
                } else if ("/app.js".equals(path)) {
                    sendSimple(out, 200, "OK", "application/javascript; charset=utf-8", appJs, keepAlive);
                } else if ("/favicon.svg".equals(path)) {
                    sendSimple(out, 200, "OK", "image/svg+xml", faviconSvg, keepAlive);
                } else if ("/favicon.ico".equals(path)) {
                    sendSimple(out, 204, "No Content", "image/x-icon", new byte[0], keepAlive);
                } else {
                    sendSimple(out, 404, "Not Found", "text/plain", "Not Found".getBytes(StandardCharsets.ISO_8859_1), keepAlive);
                }
                if (!keepAlive) return;
            }
        } catch (Exception ignored) {
        } finally {
            try { sock.close(); } catch (IOException ignored) {}
            activeConns.decrementAndGet();
        }
    }

    private int readByte(InputStream in, byte[] hbuf, int[] st) throws IOException {
        if (st[1] > 0) {
            int b = hbuf[st[0]++] & 0xFF;
            st[1]--;
            return b;
        }
        int n = in.read(hbuf, 0, hbuf.length);
        if (n <= 0) return -1;
        st[0] = 1; st[1] = n - 1;
        return hbuf[0] & 0xFF;
    }

    private long drainChunked(InputStream in, byte[] hbuf, int[] st, byte[] dbuf) throws IOException {
        long total = 0;
        while (running.get()) {
            StringBuilder sb = new StringBuilder();
            int prev = -1;
            while (true) {
                int b = readByte(in, hbuf, st);
                if (b < 0) return total;
                if (prev == '\r' && b == '\n') break;
                if (b != '\r') sb.append((char) b);
                prev = b;
            }
            String hex = sb.toString().trim();
            int semi = hex.indexOf(';');
            if (semi >= 0) hex = hex.substring(0, semi);
            int csz;
            try { csz = Integer.parseInt(hex, 16); } catch (Exception e) { return total; }
            if (csz <= 0) { readByte(in, hbuf, st); readByte(in, hbuf, st); return total; }
            int rem = csz;
            if (st[1] > 0) {
                int take = Math.min(st[1], rem);
                st[0] += take; st[1] -= take; rem -= take; total += take;
                totalRx.addAndGet(take);
            }
            while (rem > 0 && running.get()) {
                int n = in.read(dbuf, 0, Math.min(dbuf.length, rem));
                if (n <= 0) return total;
                rem -= n; total += n;
                totalRx.addAndGet(n);
            }
            readByte(in, hbuf, st);
            readByte(in, hbuf, st);
        }
        return total;
    }

    private static void sendSimple(OutputStream out, int code, String reason, String ctype, byte[] body, boolean ka) throws IOException {
        String h = "HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: " + ctype +
            "\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store, no-cache, must-revalidate, no-transform\r\nPragma: no-cache\r\nX-Accel-Buffering: no\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Expose-Headers: *\r\nConnection: " +
            (ka ? "keep-alive" : "close") + "\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.ISO_8859_1));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private static int findHeaderEnd(byte[] b, int off, int len) {
        int end = off + len - 3;
        for (int i = off; i < end; i++) {
            if (b[i] == '\r' && b[i + 1] == '\n' && b[i + 2] == '\r' && b[i + 3] == '\n') return i;
        }
        return -1;
    }

    private static long parseLong(String q, String key, long def) {
        if (q == null || q.isEmpty()) return def;
        for (String p : q.split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).equalsIgnoreCase(key)) {
                try { return Long.parseLong(p.substring(eq + 1)); } catch (Exception ignored) {}
            }
        }
        return def;
    }

    private static double parseDouble(String q, String key) {
        if (q == null || q.isEmpty()) return 0;
        for (String p : q.split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).equalsIgnoreCase(key)) {
                try { return Double.parseDouble(p.substring(eq + 1)); } catch (Exception ignored) {}
            }
        }
        return 0;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
