package dev.materialhost.app;

import android.os.Build;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class HostServer {

    public static final class NicInfo {
        public final String iface;
        public final String ip;
        public final long txBytes;
        public final long rxBytes;

        public NicInfo(String iface, String ip, long txBytes, long rxBytes) {
            this.iface = iface;
            this.ip = ip;
            this.txBytes = txBytes;
            this.rxBytes = rxBytes;
        }
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger activeConns = new AtomicInteger(0);
    private final AtomicLong totalTx = new AtomicLong(0);
    private final AtomicLong totalRx = new AtomicLong(0);
    private final ConcurrentHashMap<String, AtomicLong> ipTx = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> ipRx = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Socket> liveSockets = new CopyOnWriteArrayList<>();

    private volatile int port = 9000;
    private volatile String lastError = null;
    private ServerSocket tcpSocket;
    private DatagramSocket udpSocket;
    private static byte[] payload;

    private static synchronized byte[] getPayload() {
        if (payload == null) {
            payload = new byte[262144];
            long s = 0x9E3779B97F4A7C15L;
            for (int i = 0; i < payload.length; i++) {
                s ^= (s >>> 12);
                s ^= (s << 25);
                s ^= (s >>> 27);
                payload[i] = (byte) ((s * 0x2545F4914F6CDD1DL) >>> 56);
            }
        }
        return payload;
    }

    public boolean isRunning() { return running.get(); }
    public int getPort() { return port; }
    public int getActiveConns() { return activeConns.get(); }
    public long getTotalTx() { return totalTx.get(); }
    public long getTotalRx() { return totalRx.get(); }
    public String getLastError() { return lastError; }

    public synchronized boolean start(int listenPort) {
        stop();
        this.port = listenPort;
        this.lastError = null;
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            try { ss.setReceiveBufferSize(2 * 1024 * 1024); } catch (Throwable ignored) {}
            ss.bind(new InetSocketAddress("0.0.0.0", listenPort), 128);
            this.tcpSocket = ss;
            running.set(true);

            Thread acceptThread = new Thread(this::acceptLoop, "mh-accept");
            acceptThread.start();

            try {
                DatagramSocket ds = new DatagramSocket(null);
                ds.setReuseAddress(true);
                ds.setBroadcast(true);
                ds.bind(new InetSocketAddress("0.0.0.0", listenPort));
                this.udpSocket = ds;
                Thread udpThread = new Thread(this::udpLoop, "mh-udp");
                udpThread.start();
            } catch (Throwable ignored) {}

            return true;
        } catch (Throwable t) {
            this.lastError = t.getMessage() != null ? t.getMessage() : "Bind failed";
            stop();
            return false;
        }
    }

    public synchronized void stop() {
        running.set(false);
        if (tcpSocket != null) {
            try { tcpSocket.close(); } catch (Throwable ignored) {}
            tcpSocket = null;
        }
        if (udpSocket != null) {
            try { udpSocket.close(); } catch (Throwable ignored) {}
            udpSocket = null;
        }
        for (Socket s : liveSockets) {
            try { s.close(); } catch (Throwable ignored) {}
        }
        liveSockets.clear();
    }

    private void udpLoop() {
        byte[] buf = new byte[128];
        String model = Build.MODEL != null ? Build.MODEL.replace("|", "_") : "Android";
        byte[] reply = ("ML_HOST|" + model + "|" + port).getBytes(StandardCharsets.US_ASCII);
        DatagramSocket ds = this.udpSocket;
        while (running.get() && ds != null && !ds.isClosed()) {
            try {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                ds.receive(pkt);
                String msg = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.US_ASCII);
                if (msg.startsWith("ML_DISCOVER")) {
                    DatagramPacket resp = new DatagramPacket(reply, reply.length, pkt.getAddress(), pkt.getPort());
                    ds.send(resp);
                }
            } catch (Throwable ignored) {
                if (!running.get()) break;
            }
        }
    }

    private void acceptLoop() {
        ServerSocket ss = this.tcpSocket;
        while (running.get() && ss != null && !ss.isClosed()) {
            try {
                Socket s = ss.accept();
                if (!running.get()) {
                    try { s.close(); } catch (Throwable ignored) {}
                    break;
                }
                s.setTcpNoDelay(true);
                try { s.setSendBufferSize(2 * 1024 * 1024); } catch (Throwable ignored) {}
                try { s.setReceiveBufferSize(2 * 1024 * 1024); } catch (Throwable ignored) {}
                liveSockets.add(s);
                Thread t = new Thread(() -> handleClient(s), "mh-worker");
                t.setPriority(Thread.MAX_PRIORITY);
                t.start();
            } catch (Throwable ignored) {
                if (!running.get()) break;
            }
        }
    }

    private void addIpStat(ConcurrentHashMap<String, AtomicLong> map, String ip, long delta) {
        AtomicLong al = map.get(ip);
        if (al == null) {
            al = new AtomicLong(0);
            AtomicLong prev = map.putIfAbsent(ip, al);
            if (prev != null) al = prev;
        }
        al.addAndGet(delta);
    }

    private void handleClient(Socket s) {
        activeConns.incrementAndGet();
        String localIp = s.getLocalAddress() != null ? s.getLocalAddress().getHostAddress() : "0.0.0.0";
        try {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            int cmd = in.read();
            if (cmd == 'P') {
                byte[] buf = new byte[8];
                while (running.get()) {
                    int got = 0;
                    while (got < 8) {
                        int n = in.read(buf, got, 8 - got);
                        if (n <= 0) return;
                        got += n;
                    }
                    out.write(buf, 0, 8);
                    out.flush();
                }
            } else if (cmd == 'D') {
                byte[] chunk = getPayload();
                long acc = 0;
                while (running.get()) {
                    out.write(chunk);
                    acc += chunk.length;
                    if (acc >= 1048576) {
                        totalTx.addAndGet(acc);
                        addIpStat(ipTx, localIp, acc);
                        acc = 0;
                    }
                }
                if (acc > 0) {
                    totalTx.addAndGet(acc);
                    addIpStat(ipTx, localIp, acc);
                }
            } else if (cmd == 'U') {
                byte[] drain = new byte[262144];
                long acc = 0;
                while (running.get()) {
                    int n = in.read(drain);
                    if (n <= 0) break;
                    acc += n;
                    if (acc >= 1048576) {
                        totalRx.addAndGet(acc);
                        addIpStat(ipRx, localIp, acc);
                        acc = 0;
                    }
                }
                if (acc > 0) {
                    totalRx.addAndGet(acc);
                    addIpStat(ipRx, localIp, acc);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            activeConns.decrementAndGet();
            liveSockets.remove(s);
            try { s.close(); } catch (Throwable ignored) {}
        }
    }

    public List<NicInfo> getLocalNics() {
        List<NicInfo> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String name = ni.getName();
                if (name == null) continue;
                String l = name.toLowerCase();
                if (l.startsWith("tun") || l.startsWith("dummy")) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        String ip = a.getHostAddress();
                        AtomicLong tx = ipTx.get(ip);
                        AtomicLong rx = ipRx.get(ip);
                        out.add(new NicInfo(name, ip, tx != null ? tx.get() : 0L, rx != null ? rx.get() : 0L));
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }
}
