package app.ludo.atharva.network;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import app.ludo.atharva.protocol.Commands;
import app.ludo.atharva.protocol.Events;
import app.ludo.atharva.protocol.Serialization;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TCP Socket Client allowing this app's Remote Page to also control another
 * device running Ludo King on the same Wi-Fi network.
 */
public class ControllerClient {

    private static final String TAG = "ControllerClient";

    public interface Listener {
        void onConnected();
        void onDisconnected(String reason);
        void onPairSuccess(String token);
        void onPairFailed(String message);
        void onEventReceived(String event, JSONObject payload);
        void onLog(String log);
    }

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final long PAIR_TIMEOUT_MS = 5000L;
    private static final long RECONNECT_BASE_MS = 1000L;
    private static final long RECONNECT_MAX_MS = 10000L;

    private Socket socket;
    private volatile PrintWriter writer;
    private BufferedReader reader;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService writeExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile Listener listener;
    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private final AtomicBoolean userRequestedDisconnect = new AtomicBoolean(false);
    private volatile String sessionToken = null;
    private volatile String targetHost = null;
    private volatile int targetPort = LocalConnection.DEFAULT_PORT;
    private volatile String targetPin = Commands.AUTO_PIN;

    private volatile boolean autoReconnect = false;
    private int reconnectAttempt = 0;
    private final Runnable reconnectRunnable = this::attemptReconnect;

    private volatile boolean pairAttemptInProgress = false;
    private int pairAttempt = 0;
    private final Runnable pairTimeoutRunnable = this::handlePairTimeout;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setAutoReconnect(boolean enabled) {
        this.autoReconnect = enabled;
        if (!enabled) {
            mainHandler.removeCallbacks(reconnectRunnable);
        }
    }

    public boolean isAutoReconnectEnabled() {
        return autoReconnect;
    }

    public void connect(String host, int port, String pin) {
        disconnectInternal();
        isRunning.set(true);
        userRequestedDisconnect.set(false);
        targetHost = host;
        targetPort = port;
        targetPin = (pin == null || pin.trim().isEmpty()) ? Commands.AUTO_PIN : pin.trim();
        reconnectAttempt = 0;
        pairAttempt = 0;
        openSocket();
    }

    private void openSocket() {
        final String host = targetHost;
        final int port = targetPort;
        if (host == null || !isRunning.get()) return;

        ioExecutor.execute(() -> {
            try {
                log("[WIFI] Connecting to " + host + ":" + port + "â€¦");
                Socket s = new Socket();
                s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                s.setTcpNoDelay(true);
                socket = s;

                writer = new PrintWriter(new BufferedWriter(
                        new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8)), true);
                reader = new BufferedReader(
                        new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));

                reconnectAttempt = 0;
                log("[WIFI] Socket connected â€” pairingâ€¦");
                post(() -> {
                    if (listener != null) listener.onConnected();
                });

                sendPairRequest();

                String line;
                while (isRunning.get() && (line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    handleIncomingLine(line);
                }
                handleConnectionLost(isRunning.get() ? "Game closed the connection" : null);
            } catch (Exception e) {
                if (!isRunning.get() || userRequestedDisconnect.get()) return;
                handleConnectionLost("Could not reach the game (" + safeMessage(e) + ")");
            }
        });
    }

    private void sendPairRequest() {
        if (sessionToken != null || !isRunning.get()) return;
        pairAttempt++;
        pairAttemptInProgress = true;
        try {
            JSONObject pairParams = new JSONObject();
            pairParams.put(Commands.FIELD_PIN, targetPin);
            sendRaw(Serialization.buildCommandJson(Commands.PAIR_REQUEST, null, pairParams));
        } catch (Exception e) {
            log("[WIFI] Pair request failed: " + safeMessage(e));
        }
        mainHandler.removeCallbacks(pairTimeoutRunnable);
        mainHandler.postDelayed(pairTimeoutRunnable, PAIR_TIMEOUT_MS);
    }

    private void handlePairTimeout() {
        if (!isRunning.get() || sessionToken != null || !pairAttemptInProgress) return;
        if (socket == null || socket.isClosed()) return;
        if (pairAttempt < 4) {
            log("[WIFI] No answer yet â€” retrying pairing (" + pairAttempt + "/3)â€¦");
            sendPairRequest();
        } else {
            post(() -> {
                if (listener != null) listener.onPairFailed("Game did not answer the pairing");
            });
        }
    }

    private void handleIncomingLine(String line) {
        try {
            JSONObject json = Serialization.parseJson(line);
            String event = json.optString(Events.FIELD_EVENT, "");

            if (Events.PAIR_ACCEPTED.equals(event)) {
                pairAttemptInProgress = false;
                mainHandler.removeCallbacks(pairTimeoutRunnable);
                boolean firstPair = (sessionToken == null);
                sessionToken = json.optString(Events.FIELD_TOKEN, "");
                pairAttempt = 0;
                if (firstPair) log("[WIFI] Paired with target game");
                post(() -> {
                    if (listener != null) listener.onPairSuccess(sessionToken);
                });
            } else if (Events.PAIR_REJECTED.equals(event)) {
                pairAttemptInProgress = false;
                mainHandler.removeCallbacks(pairTimeoutRunnable);
                String msg = json.optString(Events.FIELD_MESSAGE, "Pairing rejected");
                log("[WIFI] " + msg);
                post(() -> {
                    if (listener != null) listener.onPairFailed(msg);
                });
            } else if (Events.STATE_UPDATE.equals(event) || Events.TURN_CHANGED.equals(event)
                    || Events.DICE_ROLLED.equals(event) || Events.PLAYER_WON.equals(event)) {
                log("[WIFI] " + event);
            }

            final String evt = event;
            post(() -> {
                if (listener != null) listener.onEventReceived(evt, json);
            });
        } catch (Exception ignored) {
        }
    }

    public void sendCommand(String command, JSONObject params) {
        if (!isRunning.get() || sessionToken == null) {
            log("[WIFI] Not connected â€” cannot send " + command);
            return;
        }
        final String json = Serialization.buildCommandJson(command, sessionToken, params);
        writeExecutor.execute(() -> {
            PrintWriter w = writer;
            if (w == null) return;
            try {
                w.println(json);
                w.flush();
                if (w.checkError()) {
                    handleConnectionLost("Write failed");
                }
            } catch (Exception e) {
                handleConnectionLost(safeMessage(e));
            }
        });
    }

    public void sendKeepAlive() {
        if (!isRunning.get() || sessionToken == null) return;
        sendCommand(Commands.GET_STATE, null);
    }

    private void sendRaw(String msg) {
        writeExecutor.execute(() -> {
            PrintWriter w = writer;
            if (w == null) return;
            try {
                w.println(msg);
                w.flush();
            } catch (Exception ignored) {
            }
        });
    }

    private void handleConnectionLost(String reason) {
        if (sessionToken != null || reason != null) {
            if (reason != null) log("[WIFI] " + reason);
            sessionToken = null;
            pairAttemptInProgress = false;
            mainHandler.removeCallbacks(pairTimeoutRunnable);
            closeSocket();

            post(() -> {
                if (listener != null) listener.onDisconnected(
                        reason == null ? "Disconnected" : reason);
            });

            if (autoReconnect && !userRequestedDisconnect.get() && isRunning.get()) {
                scheduleReconnect();
            }
        }
    }

    private void scheduleReconnect() {
        long delay = Math.min(RECONNECT_BASE_MS * (1L << Math.min(reconnectAttempt, 4)),
                RECONNECT_MAX_MS);
        reconnectAttempt++;
        log("[WIFI] Reconnecting in " + delay / 1000 + "sâ€¦");
        mainHandler.removeCallbacks(reconnectRunnable);
        mainHandler.postDelayed(reconnectRunnable, delay);
    }

    private void attemptReconnect() {
        if (!isRunning.get() || userRequestedDisconnect.get() || targetHost == null) return;
        if (sessionToken != null) return;
        openSocket();
    }

    public synchronized void disconnect() {
        userRequestedDisconnect.set(true);
        disconnectInternal();
    }

    private void disconnectInternal() {
        isRunning.set(false);
        userRequestedDisconnect.set(true);
        mainHandler.removeCallbacks(reconnectRunnable);
        mainHandler.removeCallbacks(pairTimeoutRunnable);
        sessionToken = null;
        pairAttemptInProgress = false;
        closeSocket();
        post(() -> {
            if (listener != null) listener.onDisconnected("Disconnected");
        });
    }

    private void closeSocket() {
        final Socket s = socket;
        socket = null;
        writer = null;
        reader = null;
        if (s != null && !s.isClosed()) {
            ioExecutor.execute(() -> {
                try {
                    s.close();
                } catch (Exception ignored) {
                }
            });
        }
    }

    public boolean isConnected() {
        return isRunning.get() && socket != null && sessionToken != null;
    }

    public boolean isPaired() {
        return sessionToken != null && socket != null;
    }

    public String getHost() {
        return targetHost;
    }

    private void post(Runnable r) {
        mainHandler.post(r);
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private void log(String msg) {
        Log.d(TAG, msg);
        post(() -> {
            if (listener != null) listener.onLog(msg);
        });
    }
}
