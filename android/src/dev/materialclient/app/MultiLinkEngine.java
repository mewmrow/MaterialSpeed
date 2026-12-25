package dev.materialclient.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.PowerManager;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class MultiLinkEngine {

    public static final int PHASE_IDLE = 0;
    public static final int PHASE_PING = 1;
    public static final int PHASE_DOWNLOAD = 2;
    public static final int PHASE_UPLOAD = 3;
    public static final int PHASE_DONE = 4;

    public static final class AdapterInfo {
        public final String id;
        public final String name;
        public final String typeLabel;
        public final String localIp;
        public final int prefixLen;
        public final String broadcastIp;
        public final Network network;
        public final boolean manual;
        public String targetIp;
        public double liveMbps;
        public double dlMbps;
        public double ulMbps;

        public AdapterInfo(String id, String name, String typeLabel, String localIp, int prefixLen, String broadcastIp, Network network, boolean manual) {
            this.id = id;
            this.name = name;
            this.typeLabel = typeLabel;
            this.localIp = localIp;
            this.prefixLen = prefixLen;
            this.broadcastIp = broadcastIp;
            this.network = network;
            this.manual = manual;
            this.targetIp = "";
        }

        public String displayLabel() {
            if (manual) return targetIp;
            return typeLabel + " · " + name + " → " + targetIp;
        }
    }

    public static final class Snapshot {
        public final int phase;
        public final double totalMbps;
        public final double peakMbps;
        public final double dlFinalMbps;
        public final double ulFinalMbps;
        public final double pingMs;
        public final double jitterMs;
        public final float progress;
        public final double[] perLinkMbps;
        public final String[] perLinkLabels;
        public final int activeLinks;
        public final int activeStreams;

        public Snapshot(int phase, double totalMbps, double peakMbps, double dlFinalMbps, double ulFinalMbps,
                        double pingMs, double jitterMs, float progress,
                        double[] perLinkMbps, String[] perLinkLabels,
                        int activeLinks, int activeStreams) {
            this.phase = phase;
            this.totalMbps = totalMbps;
            this.peakMbps = peakMbps;
            this.dlFinalMbps = dlFinalMbps;
            this.ulFinalMbps = ulFinalMbps;
            this.pingMs = pingMs;
            this.jitterMs = jitterMs;
            this.progress = progress;
            this.perLinkMbps = perLinkMbps;
            this.perLinkLabels = perLinkLabels;
            this.activeLinks = activeLinks;
            this.activeStreams = activeStreams;
        }
    }

    public interface Listener {
        void onSnapshot(Snapshot snap);
        void onFinished(Snapshot finalSnap, boolean cancelled, String error);
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<Socket> activeSockets = new CopyOnWriteArrayList<>();
    private final List<ConnectivityManager.NetworkCallback> heldCallbacks = new ArrayList<>();
    private ExecutorService runExec;
    private static byte[] uploadChunk;

    private static synchronized byte[] getUploadChunk() {
        if (uploadChunk == null) {
            uploadChunk = new byte[262144];
            long s = 0x9E3779B97F4A7C15L;
            for (int i = 0; i < uploadChunk.length; i++) {
                s ^= (s >>> 12);
                s ^= (s << 25);
                s ^= (s >>> 27);
                uploadChunk[i] = (byte) ((s * 0x2545F4914F6CDD1DL) >>> 56);
            }
        }
        return uploadChunk;
    }

    public boolean isRunning() {
        return running.get();
    }

    public void holdMultiNetworks(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            releaseMultiNetworks(ctx);
            int[] transports = new int[] {
                NetworkCapabilities.TRANSPORT_WIFI,
                NetworkCapabilities.TRANSPORT_ETHERNET
            };
            for (int t : transports) {
                try {
                    NetworkRequest req = new NetworkRequest.Builder()
                        .addTransportType(t)
                        .build();
                    ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback();
                    cm.requestNetwork(req, cb);
                    heldCallbacks.add(cb);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    public void releaseMultiNetworks(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                for (ConnectivityManager.NetworkCallback cb : heldCallbacks) {
                    try { cm.unregisterNetworkCallback(cb); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        heldCallbacks.clear();
    }

    public static List<AdapterInfo> discoverAdapters(Context ctx) {
        LinkedHashMap<String, AdapterInfo> map = new LinkedHashMap<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network[] nets = cm.getAllNetworks();
                if (nets != null) {
                    for (Network net : nets) {
                        LinkProperties lp = cm.getLinkProperties(net);
                        NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                        if (lp == null) continue;
                        String iface = lp.getInterfaceName();
                        if (iface == null || iface.isEmpty()) iface = "net";
                        String type = classifyTransport(nc, iface);
                        if ("VPN".equals(type)) continue;
                        for (LinkAddress la : lp.getLinkAddresses()) {
                            InetAddress addr = la.getAddress();
                            if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                                String ip = addr.getHostAddress();
                                int pref = la.getPrefixLength();
                                String bcast = computeBroadcast(addr.getAddress(), pref);
                                String key = iface + "|" + ip;
                                map.put(key, new AdapterInfo(key, iface, type, ip, pref, bcast, net, false));
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String name = ni.getName();
                if (name == null) continue;
                String lower = name.toLowerCase();
                if (lower.startsWith("tun") || lower.startsWith("dummy") || lower.startsWith("lo")) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress addr = ia.getAddress();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                        String ip = addr.getHostAddress();
                        String key = name + "|" + ip;
                        if (!map.containsKey(key)) {
                            int pref = ia.getNetworkPrefixLength();
                            String bcast = ia.getBroadcast() != null
                                ? ia.getBroadcast().getHostAddress()
                                : computeBroadcast(addr.getAddress(), pref);
                            String type = classifyByName(name);
                            map.put(key, new AdapterInfo(key, name, type, ip, pref, bcast, null, false));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        List<AdapterInfo> list = new ArrayList<>(map.values());
        Collections.sort(list, (a, b) -> Integer.compare(typeRank(a.typeLabel), typeRank(b.typeLabel)));
        return list;
    }

    public static List<String> parseTargetIps(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String[] tokens = raw.split("[,;\\s\\r\\n]+");
        Set<String> seen = new LinkedHashSet<>();
        for (String t : tokens) {
            String s = t.trim();
            if (!s.isEmpty() && seen.add(s)) {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * Automatically builds the optimal multi-NIC link plan from a plain list of Host IPs.
     * - Single Host IP: binds across all local LAN adapters on that subnet (or all LAN adapters if routed)
     * - Multiple Host IPs (e.g. 10.0.1.1, 10.0.2.1, 10.0.3.1): pairs each IP with its matching local adapter
     */
    public static List<AdapterInfo> buildAutoPlan(Context ctx, List<String> targetIps) {
        List<AdapterInfo> adapters = discoverAdapters(ctx);
        List<AdapterInfo> plan = new ArrayList<>();
        if (targetIps == null || targetIps.isEmpty()) return plan;

        if (targetIps.size() == 1) {
            String target = targetIps.get(0);
            List<AdapterInfo> sameSub = new ArrayList<>();
            List<AdapterInfo> lanAdapters = new ArrayList<>();
            for (AdapterInfo a : adapters) {
                if (isSameSubnet(a.localIp, a.prefixLen, target)) {
                    sameSub.add(a);
                }
                if (!"Cellular".equals(a.typeLabel)) {
                    lanAdapters.add(a);
                }
            }
            List<AdapterInfo> chosen = !sameSub.isEmpty() ? sameSub : (!lanAdapters.isEmpty() ? lanAdapters : adapters);
            if (chosen.isEmpty()) {
                AdapterInfo m = new AdapterInfo("auto|" + target, "auto", "Link", "", 24, "255.255.255.255", null, true);
                m.targetIp = target;
                plan.add(m);
            } else {
                for (AdapterInfo a : chosen) {
                    AdapterInfo copy = new AdapterInfo(a.id + "|" + target, a.name, a.typeLabel, a.localIp, a.prefixLen, a.broadcastIp, a.network, false);
                    copy.targetIp = target;
                    plan.add(copy);
                }
            }
            return plan;
        }

        // Multiple target IPs: match each to its subnet adapter, avoiding reusing already-assigned adapter when possible
        Set<String> usedAdapters = new LinkedHashSet<>();
        for (int idx = 0; idx < targetIps.size(); idx++) {
            String target = targetIps.get(idx);
            AdapterInfo match = null;
            for (AdapterInfo a : adapters) {
                if (!usedAdapters.contains(a.id) && isSameSubnet(a.localIp, a.prefixLen, target)) {
                    match = a;
                    break;
                }
            }
            if (match == null) {
                for (AdapterInfo a : adapters) {
                    if (isSameSubnet(a.localIp, a.prefixLen, target)) {
                        match = a;
                        break;
                    }
                }
            }
            if (match != null) {
                usedAdapters.add(match.id);
                AdapterInfo copy = new AdapterInfo(match.id + "|" + target, match.name, match.typeLabel, match.localIp, match.prefixLen, match.broadcastIp, match.network, false);
                copy.targetIp = target;
                plan.add(copy);
            } else {
                AdapterInfo m = new AdapterInfo("manual_" + idx + "|" + target, "link" + (idx + 1), "Link", "", 24, "255.255.255.255", null, true);
                m.targetIp = target;
                plan.add(m);
            }
        }
        return plan;
    }

    private static boolean isSameSubnet(String localIp, int prefixLen, String targetIp) {
        try {
            long a = ipv4ToLong(localIp);
            long b = ipv4ToLong(targetIp);
            if (a < 0 || b < 0) return false;
            int p = (prefixLen <= 0 || prefixLen > 32) ? 24 : prefixLen;
            long mask = (0xFFFFFFFFL << (32 - p)) & 0xFFFFFFFFL;
            return (a & mask) == (b & mask);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static long ipv4ToLong(String ip) {
        if (ip == null) return -1;
        String[] parts = ip.trim().split("\\.");
        if (parts.length != 4) return -1;
        long r = 0;
        for (int i = 0; i < 4; i++) {
            int v = Integer.parseInt(parts[i]);
            if (v < 0 || v > 255) return -1;
            r = (r << 8) | v;
        }
        return r;
    }

    private static int typeRank(String t) {
        if ("Ethernet".equals(t)) return 0;
        if ("USB".equals(t)) return 1;
        if ("Wi-Fi".equals(t)) return 2;
        if ("Cellular".equals(t)) return 3;
        return 4;
    }

    private static String classifyTransport(NetworkCapabilities nc, String iface) {
        if (nc != null) {
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "VPN";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "Cellular";
        }
        return classifyByName(iface);
    }

    private static String classifyByName(String iface) {
        String l = iface.toLowerCase();
        if (l.startsWith("eth") || l.startsWith("en")) return "Ethernet";
        if (l.startsWith("usb") || l.startsWith("rndis") || l.startsWith("ncm")) return "USB";
        if (l.startsWith("wlan") || l.startsWith("ap") || l.startsWith("swlan")) return "Wi-Fi";
        if (l.startsWith("rmnet") || l.startsWith("ccmni") || l.startsWith("pdp")) return "Cellular";
        return "Link";
    }

    private static String computeBroadcast(byte[] ipv4, int prefixLen) {
        if (ipv4 == null || ipv4.length != 4 || prefixLen < 0 || prefixLen > 32) return "255.255.255.255";
        int ip = ((ipv4[0] & 0xFF) << 24) | ((ipv4[1] & 0xFF) << 16) | ((ipv4[2] & 0xFF) << 8) | (ipv4[3] & 0xFF);
        int mask = prefixLen == 0 ? 0 : (int) (0xFFFFFFFFL << (32 - prefixLen));
        int bcast = ip | (~mask);
        return ((bcast >>> 24) & 0xFF) + "." + ((bcast >>> 16) & 0xFF) + "." + ((bcast >>> 8) & 0xFF) + "." + (bcast & 0xFF);
    }

    public static List<String> scanLanHostIps(Context ctx, int port, int timeoutMs) {
        List<AdapterInfo> adapters = discoverAdapters(ctx);
        Set<String> found = Collections.synchronizedSet(new LinkedHashSet<>());
        if (adapters.isEmpty()) return new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(adapters.size());
        byte[] probe = "ML_DISCOVER".getBytes(StandardCharsets.US_ASCII);

        for (AdapterInfo a : adapters) {
            final AdapterInfo adapter = a;
            new Thread(() -> {
                DatagramSocket ds = null;
                try {
                    ds = new DatagramSocket(null);
                    ds.setReuseAddress(true);
                    ds.setBroadcast(true);
                    if (adapter.network != null) {
                        try { adapter.network.bindSocket(ds); } catch (Throwable ignored) {}
                    }
                    if (!adapter.manual && adapter.localIp != null && !adapter.localIp.isEmpty()) {
                        ds.bind(new InetSocketAddress(InetAddress.getByName(adapter.localIp), 0));
                    } else {
                        ds.bind(new InetSocketAddress(0));
                    }
                    ds.setSoTimeout(220);

                    for (int attempt = 0; attempt < 2; attempt++) {
                        if (adapter.broadcastIp != null && !adapter.broadcastIp.isEmpty()) {
                            try {
                                ds.send(new DatagramPacket(probe, probe.length, InetAddress.getByName(adapter.broadcastIp), port));
                            } catch (Throwable ignored) {}
                        }
                        try {
                            ds.send(new DatagramPacket(probe, probe.length, InetAddress.getByName("255.255.255.255"), port));
                        } catch (Throwable ignored) {}
                    }

                    long deadline = System.currentTimeMillis() + timeoutMs;
                    byte[] buf = new byte[256];
                    while (System.currentTimeMillis() < deadline) {
                        DatagramPacket rx = new DatagramPacket(buf, buf.length);
                        try {
                            ds.receive(rx);
                            String msg = new String(rx.getData(), 0, rx.getLength(), StandardCharsets.US_ASCII).trim();
                            if (msg.startsWith("ML_HOST|")) {
                                found.add(rx.getAddress().getHostAddress());
                            }
                        } catch (Throwable ignored) {}
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (ds != null) {
                        try { ds.close(); } catch (Throwable ignored) {}
                    }
                    latch.countDown();
                }
            }, "ml-scan-" + adapter.name).start();
        }

        try { latch.await(); } catch (InterruptedException ignored) {}
        return new ArrayList<>(found);
    }

    private Socket openBoundSocket(AdapterInfo adapter, int port) throws Exception {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        try { s.setReceiveBufferSize(2 * 1024 * 1024); } catch (Throwable ignored) {}
        try { s.setSendBufferSize(2 * 1024 * 1024); } catch (Throwable ignored) {}
        if (adapter.network != null) {
            adapter.network.bindSocket(s);
        }
        if (!adapter.manual && adapter.localIp != null && !adapter.localIp.isEmpty()) {
            try {
                s.bind(new InetSocketAddress(InetAddress.getByName(adapter.localIp), 0));
            } catch (Throwable ignored) {}
        }
        activeSockets.add(s);
        s.connect(new InetSocketAddress(adapter.targetIp.trim(), port), 3500);
        return s;
    }

    public void stop() {
        running.set(false);
        for (Socket s : activeSockets) {
            try { s.close(); } catch (Throwable ignored) {}
        }
        activeSockets.clear();
    }

    public void startTest(Context ctx, String rawIps, int port, int streamsPerLink, int durationSec, Listener listener) {
        if (!running.compareAndSet(false, true)) return;

        final List<String> parsedIps = parseTargetIps(rawIps);
        if (parsedIps.isEmpty()) {
            running.set(false);
            listener.onFinished(null, false, "Enter at least one Host IP");
            return;
        }

        final List<AdapterInfo> active = buildAutoPlan(ctx, parsedIps);
        if (active.isEmpty()) {
            running.set(false);
            listener.onFinished(null, false, "No active network route available");
            return;
        }

        if (runExec == null || runExec.isShutdown()) {
            runExec = Executors.newSingleThreadExecutor();
        }

        runExec.execute(() -> {
            PowerManager.WakeLock wl = null;
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MaterialClient::Bench");
                    wl.acquire((durationSec * 2L + 20L) * 1000L);
                }
            } catch (Throwable ignored) {}

            final int nLinks = active.size();
            final String[] labels = new String[nLinks];
            for (int i = 0; i < nLinks; i++) labels[i] = active.get(i).displayLabel();

            double pingMs = 0;
            double jitterMs = 0;
            double dlFinal = 0;
            double ulFinal = 0;
            double peakOverall = 0;

            try {
                emit(listener, PHASE_PING, 0, 0, 0, 0, 0, 0, 0.04f, new double[nLinks], labels, nLinks, 1);
                double[] pj = runPingPhase(active, port);
                if (!running.get()) {
                    listener.onFinished(null, true, null);
                    return;
                }
                if (pj == null) {
                    listener.onFinished(null, false, "Could not connect to host on port " + port);
                    return;
                }
                pingMs = pj[0];
                jitterMs = pj[1];
                emit(listener, PHASE_PING, 0, 0, 0, 0, pingMs, jitterMs, 0.12f, new double[nLinks], labels, nLinks, 1);

                double[] dlRes = runTransferPhase(true, active, labels, port, streamsPerLink, durationSec,
                    pingMs, jitterMs, 0, listener);
                if (!running.get()) {
                    listener.onFinished(null, true, null);
                    return;
                }
                dlFinal = dlRes[0];
                if (dlRes[1] > peakOverall) peakOverall = dlRes[1];

                try { Thread.sleep(160); } catch (InterruptedException ignored) {}
                if (!running.get()) {
                    listener.onFinished(null, true, null);
                    return;
                }

                double[] ulRes = runTransferPhase(false, active, labels, port, streamsPerLink, durationSec,
                    pingMs, jitterMs, dlFinal, listener);
                if (!running.get()) {
                    listener.onFinished(null, true, null);
                    return;
                }
                ulFinal = ulRes[0];
                if (ulRes[1] > peakOverall) peakOverall = ulRes[1];

                double[] finalLinks = new double[nLinks];
                for (int i = 0; i < nLinks; i++) finalLinks[i] = active.get(i).dlMbps;

                Snapshot doneSnap = new Snapshot(
                    PHASE_DONE, dlFinal, peakOverall, dlFinal, ulFinal,
                    pingMs, jitterMs, 1f, finalLinks, labels,
                    nLinks, nLinks * streamsPerLink
                );
                listener.onFinished(doneSnap, false, null);
            } catch (Throwable t) {
                if (running.get()) {
                    listener.onFinished(null, false, t.getMessage() != null ? t.getMessage() : "Test failed");
                } else {
                    listener.onFinished(null, true, null);
                }
            } finally {
                running.set(false);
                for (Socket s : activeSockets) {
                    try { s.close(); } catch (Throwable ignored) {}
                }
                activeSockets.clear();
                if (wl != null) {
                    try { if (wl.isHeld()) wl.release(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private double[] runPingPhase(List<AdapterInfo> active, int port) {
        Socket s = null;
        try {
            for (AdapterInfo a : active) {
                try {
                    s = openBoundSocket(a, port);
                    s.setSoTimeout(2500);
                    break;
                } catch (Exception ignored) {}
            }
            if (s == null) return null;

            OutputStream out = s.getOutputStream();
            InputStream in = s.getInputStream();
            out.write('P');
            out.flush();

            byte[] tx = new byte[8];
            byte[] rx = new byte[8];
            int count = 20;
            double[] rtts = new double[count];
            int ok = 0;

            for (int i = 0; i < count && running.get(); i++) {
                long t0 = System.nanoTime();
                for (int b = 0; b < 8; b++) tx[b] = (byte) ((t0 >>> (b * 8)) & 0xFF);
                out.write(tx);
                out.flush();
                int got = 0;
                while (got < 8) {
                    int r = in.read(rx, got, 8 - got);
                    if (r <= 0) break;
                    got += r;
                }
                if (got < 8) break;
                double ms = (System.nanoTime() - t0) / 1_000_000.0;
                if (i >= 2) rtts[ok++] = ms;
            }
            if (ok == 0) return null;
            double[] valid = Arrays.copyOf(rtts, ok);
            double jitterSum = 0;
            for (int i = 1; i < ok; i++) jitterSum += Math.abs(valid[i] - valid[i - 1]);
            double jitter = ok > 1 ? jitterSum / (ok - 1) : 0;
            Arrays.sort(valid);
            return new double[] { valid[ok / 2], jitter };
        } catch (Throwable t) {
            return null;
        } finally {
            if (s != null) {
                activeSockets.remove(s);
                try { s.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private double[] runTransferPhase(boolean isDownload, List<AdapterInfo> active, String[] labels,
                                      int port, int streamsPerLink, int durationSec,
                                      double pingMs, double jitterMs, double dlFinalSoFar,
                                      Listener listener) {
        final int nLinks = active.size();
        final AtomicLong[] linkBytes = new AtomicLong[nLinks];
        final AtomicLong[] linkSteadyStartBytes = new AtomicLong[nLinks];
        for (int i = 0; i < nLinks; i++) {
            linkBytes[i] = new AtomicLong(0);
            linkSteadyStartBytes[i] = new AtomicLong(-1);
        }

        final AtomicBoolean phaseActive = new AtomicBoolean(true);
        final List<Socket> phaseSockets = Collections.synchronizedList(new ArrayList<>());
        final byte[] ulBuf = isDownload ? null : getUploadChunk();
        final List<Thread> threads = new ArrayList<>(nLinks * streamsPerLink);
        final AtomicLong connectedCount = new AtomicLong(0);

        for (int li = 0; li < nLinks; li++) {
            final int linkIdx = li;
            final AdapterInfo adapter = active.get(li);
            for (int si = 0; si < streamsPerLink; si++) {
                Thread t = new Thread(() -> {
                    Socket s = null;
                    try {
                        s = openBoundSocket(adapter, port);
                        phaseSockets.add(s);
                        s.setSoTimeout(3000);
                        connectedCount.incrementAndGet();

                        OutputStream out = s.getOutputStream();
                        InputStream in = s.getInputStream();
                        out.write(isDownload ? 'D' : 'U');
                        out.flush();

                        if (isDownload) {
                            byte[] buf = new byte[262144];
                            long acc = 0;
                            while (phaseActive.get() && running.get()) {
                                int n = in.read(buf);
                                if (n <= 0) break;
                                acc += n;
                                if (acc >= 262144) {
                                    linkBytes[linkIdx].addAndGet(acc);
                                    acc = 0;
                                }
                            }
                            if (acc > 0) linkBytes[linkIdx].addAndGet(acc);
                        } else {
                            long acc = 0;
                            while (phaseActive.get() && running.get()) {
                                out.write(ulBuf);
                                acc += ulBuf.length;
                                if (acc >= 262144) {
                                    linkBytes[linkIdx].addAndGet(acc);
                                    acc = 0;
                                }
                            }
                            if (acc > 0) linkBytes[linkIdx].addAndGet(acc);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (s != null) {
                            activeSockets.remove(s);
                            try { s.close(); } catch (Throwable ignored) {}
                        }
                    }
                }, (isDownload ? "ml-dl-" : "ml-ul-") + li + "-" + si);
                t.setPriority(Thread.MAX_PRIORITY);
                t.start();
                threads.add(t);
            }
        }

        long startNs = System.nanoTime();
        long steadyStartNs = -1;
        long durationNs = durationSec * 1_000_000_000L;
        long warmupNs = 400_000_000L;

        final int WIN = 6;
        long[][] histBytes = new long[nLinks][WIN];
        long[] histTime = new long[WIN];
        int histIdx = 0;
        int histFill = 0;

        double peakMbps = 0;
        double lastTotalMbps = 0;
        double[] perLink = new double[nLinks];

        while (running.get()) {
            try { Thread.sleep(50); } catch (InterruptedException ignored) {}
            long now = System.nanoTime();
            long elapsed = now - startNs;

            long[] curBytes = new long[nLinks];
            for (int i = 0; i < nLinks; i++) curBytes[i] = linkBytes[i].get();

            if (steadyStartNs < 0 && elapsed >= warmupNs) {
                steadyStartNs = now;
                for (int i = 0; i < nLinks; i++) linkSteadyStartBytes[i].set(curBytes[i]);
            }

            if (histFill > 0) {
                int oldest = histFill < WIN ? 0 : histIdx;
                double dt = (now - histTime[oldest]) / 1e9;
                if (dt > 0.02) {
                    double sumMbps = 0;
                    for (int i = 0; i < nLinks; i++) {
                        long db = Math.max(0, curBytes[i] - histBytes[i][oldest]);
                        double mbps = (db * 8.0) / (dt * 1_000_000.0);
                        perLink[i] = mbps;
                        active.get(i).liveMbps = mbps;
                        sumMbps += mbps;
                    }
                    lastTotalMbps = sumMbps;
                    if (sumMbps > peakMbps) peakMbps = sumMbps;
                }
            }

            for (int i = 0; i < nLinks; i++) histBytes[i][histIdx] = curBytes[i];
            histTime[histIdx] = now;
            histIdx = (histIdx + 1) % WIN;
            if (histFill < WIN) histFill++;

            float frac = Math.min(1f, (float) elapsed / (float) durationNs);
            float overallProg = isDownload ? (0.12f + frac * 0.44f) : (0.56f + frac * 0.44f);
            int phase = isDownload ? PHASE_DOWNLOAD : PHASE_UPLOAD;

            emit(listener, phase, lastTotalMbps, peakMbps,
                isDownload ? lastTotalMbps : dlFinalSoFar,
                isDownload ? 0 : lastTotalMbps,
                pingMs, jitterMs, overallProg,
                Arrays.copyOf(perLink, nLinks), labels,
                nLinks, (int) connectedCount.get());

            if (elapsed >= durationNs) break;
        }

        long endNs = System.nanoTime();
        phaseActive.set(false);
        synchronized (phaseSockets) {
            for (Socket s : phaseSockets) {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }
        for (Thread t : threads) {
            try { t.join(250); } catch (InterruptedException ignored) {}
        }

        double avgTotalMbps;
        if (steadyStartNs > 0 && endNs > steadyStartNs + 100_000_000L) {
            double dt = (endNs - steadyStartNs) / 1e9;
            long sumSteady = 0;
            for (int i = 0; i < nLinks; i++) {
                long b0 = linkSteadyStartBytes[i].get();
                long b1 = linkBytes[i].get();
                long db = Math.max(0, b1 - Math.max(0, b0));
                double m = (db * 8.0) / (dt * 1_000_000.0);
                if (isDownload) active.get(i).dlMbps = m; else active.get(i).ulMbps = m;
                sumSteady += db;
            }
            avgTotalMbps = (sumSteady * 8.0) / (dt * 1_000_000.0);
        } else {
            double dt = Math.max(0.1, (endNs - startNs) / 1e9);
            long sumAll = 0;
            for (int i = 0; i < nLinks; i++) {
                long b = linkBytes[i].get();
                double m = (b * 8.0) / (dt * 1_000_000.0);
                if (isDownload) active.get(i).dlMbps = m; else active.get(i).ulMbps = m;
                sumAll += b;
            }
            avgTotalMbps = (sumAll * 8.0) / (dt * 1_000_000.0);
        }
        return new double[] { avgTotalMbps, peakMbps };
    }

    private void emit(Listener l, int phase, double total, double peak, double dl, double ul,
                      double ping, double jitter, float prog, double[] perLink, String[] labels,
                      int activeLinks, int activeStreams) {
        if (l != null) {
            l.onSnapshot(new Snapshot(phase, total, peak, dl, ul, ping, jitter, prog, perLink, labels, activeLinks, activeStreams));
        }
    }
}
