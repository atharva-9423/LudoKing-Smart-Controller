package app.ludo.atharva.network;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.ludo.atharva.protocol.Commands;
import app.ludo.atharva.protocol.Events;
import app.ludo.atharva.protocol.Serialization;

/**
 * Classic Bluetooth RFCOMM Client allowing the Remote Page to connect to another
 * device running Ludo King when the two devices are paired/connected over Bluetooth.
 */
public class BluetoothControllerClient {

    private static final long PAIR_TIMEOUT_MS = 5000L;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService writeExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile ControllerClient.Listener listener;
    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private volatile BluetoothSocket socket;
    private volatile PrintWriter writer;
    private volatile BufferedReader reader;
    private volatile String sessionToken = null;
    private volatile String targetPin = Commands.AUTO_PIN;

    private volatile boolean pairAttemptInProgress = false;
    private int pairAttempt = 0;
    private final Runnable pairTimeoutRunnable = () -> {
        if (!pairAttemptInProgress || sessionToken != null) return;
        pairAttemptInProgress = false;
        if (pairAttempt < 2 && isConnected()) {
            sendPairRequest(targetPin);
            return;
        }
        notifyPairFailed("Bluetooth handshake timed out. Ensure Ludo board game is open on the other device.");
    };

    public void setListener(ControllerClient.Listener listener) {
        this.listener = listener;
    }

    public boolean isConnected() {
        return socket != null && socket.isConnected() && isRunning.get();
    }

    public boolean isPaired() {
        return isConnected() && sessionToken != null;
    }

    public interface DeviceScanListener {
        void onDeviceListUpdated(List<BluetoothDevice> devices);
        void onScanFinished(String message);
    }

    private volatile BroadcastReceiver scanReceiver;
    private volatile boolean receiverRegistered = false;

    public static boolean hasBluetoothScanPermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN)
                    == PackageManager.PERMISSION_GRANTED
                    && ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    @SuppressLint("MissingPermission")
    public List<BluetoothDevice> getPairedDevices(Context context) {
        List<BluetoothDevice> ordered = new ArrayList<>();
        if (!BluetoothConnection.hasBluetoothConnectPermission(context)) return ordered;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) return ordered;
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null) return ordered;
        for (BluetoothDevice d : bonded) {
            if (isDeviceConnected(d)) ordered.add(0, d);
            else ordered.add(d);
        }
        return ordered;
    }

    @SuppressLint("MissingPermission")
    public void startDeviceScan(Context context, DeviceScanListener scanListener) {
        stopDeviceScan(context);
        List<BluetoothDevice> found = new ArrayList<>(getPairedDevices(context));
        if (scanListener != null) {
            mainHandler.post(() -> scanListener.onDeviceListUpdated(new ArrayList<>(found)));
        }

        if (!hasBluetoothScanPermission(context)) {
            if (scanListener != null) {
                mainHandler.post(() -> scanListener.onScanFinished("Grant Bluetooth & Location permission to scan nearby devices."));
            }
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            if (scanListener != null) {
                mainHandler.post(() -> scanListener.onScanFinished("Turn on Bluetooth first."));
            }
            return;
        }

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String action = intent.getAction();
                if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                    BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (dev != null && !containsAddress(found, dev.getAddress())) {
                        found.add(dev);
                        if (scanListener != null) {
                            mainHandler.post(() -> scanListener.onDeviceListUpdated(new ArrayList<>(found)));
                        }
                    }
                } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                    stopDeviceScan(context);
                    if (scanListener != null) {
                        mainHandler.post(() -> scanListener.onScanFinished("Tap a device to connect."));
                    }
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        try {
            context.registerReceiver(receiver, filter);
            scanReceiver = receiver;
            receiverRegistered = true;
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            boolean started = adapter.startDiscovery();
            if (!started && scanListener != null) {
                mainHandler.post(() -> scanListener.onScanFinished("Showing paired devices. Tap one to connect."));
            }
        } catch (Exception e) {
            stopDeviceScan(context);
            if (scanListener != null) {
                mainHandler.post(() -> scanListener.onScanFinished("Scan error: " + e.getMessage()));
            }
        }
    }

    @SuppressLint("MissingPermission")
    public void stopDeviceScan(Context context) {
        try {
            if (BluetoothConnection.hasBluetoothConnectPermission(context)) {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter != null && adapter.isDiscovering()) {
                    adapter.cancelDiscovery();
                }
            }
        } catch (Exception ignored) {
        }
        if (receiverRegistered && scanReceiver != null && context != null) {
            try {
                context.unregisterReceiver(scanReceiver);
            } catch (Exception ignored) {
            }
        }
        receiverRegistered = false;
        scanReceiver = null;
    }

    private static boolean containsAddress(List<BluetoothDevice> list, String address) {
        if (address == null) return false;
        for (BluetoothDevice d : list) {
            if (address.equalsIgnoreCase(d.getAddress())) return true;
        }
        return false;
    }

    @SuppressLint("MissingPermission")
    public void connectToDevice(Context context, BluetoothDevice device, String pin) {
        if (device == null) return;
        stopDeviceScan(context);
        disconnect();
        if (!BluetoothConnection.hasBluetoothConnectPermission(context)) {
            notifyPairFailed("Bluetooth permission required.");
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            notifyPairFailed("Turn on Bluetooth on both devices first.");
            return;
        }

        isRunning.set(true);
        targetPin = (pin != null && !pin.trim().isEmpty()) ? pin.trim() : Commands.AUTO_PIN;

        ioExecutor.execute(() -> {
            try {
                try {
                    adapter.cancelDiscovery();
                } catch (Exception ignored) {
                }

                String devName = device.getName() != null ? device.getName() : device.getAddress();
                postLog("[BT] Connecting to " + devName + "…");
                BluetoothSocket connectedSocket = openSocketWithFallback(device);
                if (connectedSocket == null || !isRunning.get()) {
                    throw new IllegalStateException("Could not connect to " + devName + ". Make sure Ludo is open on it.");
                }

                socket = connectedSocket;
                writer = new PrintWriter(
                        new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)),
                        true);
                reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                postLog("[BT] Connected to " + devName);
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnected();
                });

                pairAttempt = 0;
                sendPairRequest(targetPin);

                String line;
                while (isRunning.get() && (line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    handleIncomingLine(line);
                }
            } catch (Exception e) {
                if (isRunning.get()) {
                    mainHandler.post(() -> {
                        if (listener != null) listener.onDisconnected(e.getMessage());
                    });
                }
            } finally {
                disconnectInternal();
            }
        });
    }

    @SuppressLint("MissingPermission")
    private BluetoothSocket openSocketWithFallback(BluetoothDevice dev) {
        try {
            BluetoothSocket s = dev.createInsecureRfcommSocketToServiceRecord(BluetoothConnection.SERVICE_UUID);
            s.connect();
            return s;
        } catch (Exception ignored) {
        }
        try {
            BluetoothSocket s = dev.createRfcommSocketToServiceRecord(BluetoothConnection.SERVICE_UUID);
            s.connect();
            return s;
        } catch (Exception ignored) {
        }
        try {
            Method m = dev.getClass().getMethod("createRfcommSocket", int.class);
            BluetoothSocket s = (BluetoothSocket) m.invoke(dev, 1);
            s.connect();
            return s;
        } catch (Exception ignored) {
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    public void connectToPairedDevices(Context context, String pin) {
        disconnect();
        if (!BluetoothConnection.hasBluetoothConnectPermission(context)) {
            notifyPairFailed("Bluetooth permission required.");
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            notifyPairFailed("Turn on Bluetooth on both devices first.");
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            notifyPairFailed("Pair the two devices in Android Bluetooth settings first.");
            return;
        }

        // Prioritize devices that Android currently reports as connected over Bluetooth
        List<BluetoothDevice> ordered = new ArrayList<>();
        for (BluetoothDevice d : bonded) {
            if (isDeviceConnected(d)) {
                ordered.add(0, d);
            } else {
                ordered.add(d);
            }
        }

        isRunning.set(true);
        targetPin = (pin != null && !pin.trim().isEmpty()) ? pin.trim() : Commands.AUTO_PIN;

        ioExecutor.execute(() -> {
            try {
                try {
                    adapter.cancelDiscovery();
                } catch (Exception ignored) {
                }

                BluetoothSocket connectedSocket = null;
                BluetoothDevice connectedDevice = null;
                for (BluetoothDevice dev : ordered) {
                    if (!isRunning.get()) break;
                    String label = dev.getName() != null ? dev.getName() : dev.getAddress();
                    postLog("[BT] Trying " + label + "â€¦");
                    try {
                        BluetoothSocket candidate = dev.createRfcommSocketToServiceRecord(BluetoothConnection.SERVICE_UUID);
                        candidate.connect();
                        connectedSocket = candidate;
                        connectedDevice = dev;
                        break;
                    } catch (Exception e) {
                        postLog("[BT] " + label + " unavailable (" + e.getMessage() + ")");
                    }
                }

                if (connectedSocket == null || !isRunning.get()) {
                    throw new IllegalStateException("No paired device is currently hosting Ludo Game.");
                }

                socket = connectedSocket;
                writer = new PrintWriter(
                        new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)),
                        true);
                reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                String devName = connectedDevice.getName() != null ? connectedDevice.getName() : connectedDevice.getAddress();
                postLog("[BT] Connected to " + devName);
                mainHandler.post(() -> {
                    if (listener != null) listener.onConnected();
                });

                pairAttempt = 0;
                sendPairRequest(targetPin);

                String line;
                while (isRunning.get() && (line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    handleIncomingLine(line);
                }
            } catch (Exception e) {
                if (isRunning.get()) {
                    mainHandler.post(() -> {
                        if (listener != null) listener.onDisconnected(e.getMessage());
                    });
                }
            } finally {
                disconnectInternal();
            }
        });
    }

    private static boolean isDeviceConnected(BluetoothDevice device) {
        try {
            Method m = device.getClass().getMethod("isConnected");
            Object res = m.invoke(device);
            return Boolean.TRUE.equals(res);
        } catch (Exception ignored) {
            return false;
        }
    }

    public void disconnect() {
        isRunning.set(false);
        disconnectInternal();
    }

    private void disconnectInternal() {
        isRunning.set(false);
        sessionToken = null;
        pairAttemptInProgress = false;
        mainHandler.removeCallbacks(pairTimeoutRunnable);
        try {
            if (reader != null) reader.close();
            if (writer != null) writer.close();
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        writer = null;
        reader = null;
    }

    private void sendPairRequest(String pin) {
        pairAttempt++;
        pairAttemptInProgress = true;
        mainHandler.removeCallbacks(pairTimeoutRunnable);
        mainHandler.postDelayed(pairTimeoutRunnable, PAIR_TIMEOUT_MS);
        try {
            JSONObject obj = new JSONObject();
            obj.put(Commands.FIELD_COMMAND, Commands.PAIR_REQUEST);
            obj.put(Commands.FIELD_PIN, pin);
            sendRawJson(obj.toString());
        } catch (Exception ignored) {
        }
    }

    public void sendCommand(String commandName, JSONObject params) {
        if (!isConnected()) return;
        try {
            JSONObject obj = params != null ? new JSONObject(params.toString()) : new JSONObject();
            obj.put(Commands.FIELD_COMMAND, commandName);
            if (sessionToken != null) {
                obj.put(Commands.FIELD_TOKEN, sessionToken);
            }
            sendRawJson(obj.toString());
        } catch (Exception ignored) {
        }
    }

    public void sendKeepAlive() {
        if (!isPaired()) return;
        sendCommand(Commands.PING, null);
    }

    private void sendRawJson(String json) {
        final PrintWriter w = writer;
        if (w == null || !isConnected()) return;
        writeExecutor.execute(() -> {
            try {
                w.println(json);
                w.flush();
            } catch (Exception ignored) {
            }
        });
    }

    private void handleIncomingLine(String line) {
        try {
            JSONObject json = Serialization.parseJson(line);
            if (json == null) return;
            String event = json.optString(Events.FIELD_EVENT, "");
            if (Events.PAIR_ACCEPTED.equals(event)) {
                pairAttemptInProgress = false;
                mainHandler.removeCallbacks(pairTimeoutRunnable);
                sessionToken = json.optString(Events.FIELD_TOKEN, null);
                mainHandler.post(() -> {
                    if (listener != null) listener.onPairSuccess(sessionToken);
                });
                sendCommand(Commands.GET_STATE, null);
                return;
            }
            if (Events.PAIR_REJECTED.equals(event)) {
                pairAttemptInProgress = false;
                mainHandler.removeCallbacks(pairTimeoutRunnable);
                String msg = json.optString(Events.FIELD_MESSAGE, "Pairing rejected");
                notifyPairFailed(msg);
                return;
            }
            mainHandler.post(() -> {
                if (listener != null) listener.onEventReceived(event, json);
            });
        } catch (Exception ignored) {
        }
    }

    private void notifyPairFailed(String msg) {
        mainHandler.post(() -> {
            if (listener != null) listener.onPairFailed(msg);
        });
    }

    private void postLog(String msg) {
        mainHandler.post(() -> {
            if (listener != null) listener.onLog(msg);
        });
    }
}
