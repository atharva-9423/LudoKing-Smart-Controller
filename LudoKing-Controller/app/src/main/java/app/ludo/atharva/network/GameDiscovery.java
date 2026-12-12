package app.ludo.atharva.network;

import android.util.Log;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import app.ludo.atharva.protocol.Commands;

/**
 * Finds another running Ludo game on the same Wi-Fi network via UDP beacon probe
 * and TCP subnet scan fallback so the unified app can also act as a Wi-Fi remote.
 */
public class GameDiscovery {

    private static final String TAG = "GameDiscovery";
    private static final long PROBE_INTERVAL_MS = 700L;
    private static final long TCP_SCAN_START_DELAY_MS = 900L;

    public interface Listener {
        void onGameFound(String host, int port, String pin, boolean autoPair);
        void onLog(String message);
    }

    private volatile boolean running = false;
    private Thread thread;
    private Thread scanThread;
    private DatagramSocket socket;
    private Listener listener;

    public synchronized void start(Listener listener) {
        this.listener = listener;
        if (running) return;
        running = true;

        thread = new Thread(this::loop, "ludo-discovery-client");
        thread.setDaemon(true);
        thread.start();

        scanThread = new Thread(this::tcpScanLoop, "ludo-tcp-scan");
        scanThread.setDaemon(true);
        scanThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
            socket = null;
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        if (scanThread != null) {
            scanThread.interrupt();
            scanThread = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void loop() {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.setSoTimeout(400);
            socket.bind(new InetSocketAddress(0));
        } catch (Exception e) {
            log("[WIFI] UDP discovery unavailable (" + e.getMessage() + ") â€” trying TCP scan");
            return;
        }

        String localIp = NetworkUtils.getLocalIpAddress();
        log("[WIFI] Searching Wi-Fi from " + localIp + "â€¦");
        byte[] probe = buildProbe().getBytes(StandardCharsets.UTF_8);
        byte[] buffer = new byte[2048];
        long lastProbe = 0L;

        while (running && socket != null && !socket.isClosed()) {
            long now = System.currentTimeMillis();
            if (now - lastProbe >= PROBE_INTERVAL_MS) {
                lastProbe = now;
                sendProbe(probe);
            }

            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                if (handleBeaconText(new String(packet.getData(), packet.getOffset(),
                        packet.getLength(), StandardCharsets.UTF_8).trim(),
                        packet.getAddress().getHostAddress(), localIp)) {
                    return;
                }
            } catch (java.net.SocketTimeoutException timeout) {
                // keep probing
            } catch (Exception e) {
                if (running) {
                    Log.d(TAG, "Discovery error: " + e.getMessage());
                }
            }
        }
    }

    private void sendProbe(byte[] probe) {
        try {
            socket.send(new DatagramPacket(probe, probe.length,
                    InetAddress.getByName("255.255.255.255"), ControllerDiscovery.DISCOVERY_PORT));
        } catch (Exception ignored) {
        }
        String subnetBroadcast = getSubnetBroadcastAddress();
        if (subnetBroadcast != null) {
            try {
                socket.send(new DatagramPacket(probe, probe.length,
                        InetAddress.getByName(subnetBroadcast), ControllerDiscovery.DISCOVERY_PORT));
            } catch (Exception ignored) {
            }
        }
    }

    private boolean handleBeaconText(String text, String packetHost, String ownIp) {
        try {
            JSONObject json = new JSONObject(text);
            if (!ControllerDiscovery.SERVICE_NAME.equals(json.optString("service", ""))) return false;
            if (json.optBoolean("probe", false)) return false;

            String host = json.optString("ip", packetHost);
            if (host == null || host.isEmpty() || "127.0.0.1".equals(host)) {
                host = packetHost;
            }
            // Skip our own phone's beacon when hunting for another device on Wi-Fi
            if (host.equals(ownIp) || "127.0.0.1".equals(packetHost)) {
                return false;
            }
            int port = json.optInt("port", LocalConnection.DEFAULT_PORT);
            String pin = json.optString("pin", "");
            boolean autoPair = json.optBoolean("autoPair", true);

            log("[WIFI] Game found at " + host + ":" + port);
            notifyFound(host, port, pin, autoPair);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void notifyFound(String host, int port, String pin, boolean autoPair) {
        stop();
        if (listener != null) {
            listener.onGameFound(host, port, pin, autoPair);
        }
    }

    private String buildProbe() {
        try {
            JSONObject json = new JSONObject();
            json.put("service", ControllerDiscovery.SERVICE_NAME);
            json.put("probe", true);
            json.put("from", "Ludo King Unified Remote");
            return json.toString();
        } catch (Exception e) {
            return "{\"service\":\"" + ControllerDiscovery.SERVICE_NAME + "\",\"probe\":true}";
        }
    }

    private void tcpScanLoop() {
        try {
            Thread.sleep(TCP_SCAN_START_DELAY_MS);
        } catch (InterruptedException e) {
            return;
        }
        while (running) {
            String ownIp = NetworkUtils.getLocalIpAddress();
            if (ownIp != null && !ownIp.isEmpty() && !ownIp.startsWith("127.")) {
                String prefix = ownIp.substring(0, ownIp.lastIndexOf('.') + 1);
                log("[WIFI] Scanning " + prefix + "x for remote Ludo host…");
                ExecutorService pool = Executors.newFixedThreadPool(24);
                AtomicReference<String> foundHost = new AtomicReference<>(null);
                List<Future<?>> futures = new ArrayList<>(254);
                try {
                    for (int i = 1; i <= 254 && running; i++) {
                        final String candidate = prefix + i;
                        if (candidate.equals(ownIp)) continue;
                        futures.add(pool.submit(() -> {
                            if (!running || foundHost.get() != null) return;
                            if (isGamePortOpen(candidate, LocalConnection.DEFAULT_PORT, 220)) {
                                foundHost.compareAndSet(null, candidate);
                            }
                        }));
                    }
                    for (Future<?> f : futures) {
                        if (!running || foundHost.get() != null) break;
                        try {
                            f.get();
                        } catch (Exception ignored) {
                        }
                    }
                } finally {
                    pool.shutdownNow();
                }
                String hit = foundHost.get();
                if (hit != null && running) {
                    log("[WIFI] Remote game found at " + hit + ":" + LocalConnection.DEFAULT_PORT);
                    notifyFound(hit, LocalConnection.DEFAULT_PORT, Commands.AUTO_PIN, true);
                    return;
                }
            }
            for (int waited = 0; waited < 3500 && running; waited += 500) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private static boolean isGamePortOpen(String host, int port, int timeoutMs) {
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(InetAddress.getByName(host), port), timeoutMs);
            try {
                s.close();
            } catch (Exception ignored) {
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String getSubnetBroadcastAddress() {
        String ip = NetworkUtils.getLocalIpAddress();
        if (ip == null || ip.isEmpty() || "127.0.0.1".equals(ip)) return null;
        int lastDot = ip.lastIndexOf('.');
        if (lastDot <= 0) return null;
        return ip.substring(0, lastDot) + ".255";
    }

    private void log(String message) {
        Log.d(TAG, message);
        if (listener != null && running) {
            listener.onLog(message);
        }
    }
}
