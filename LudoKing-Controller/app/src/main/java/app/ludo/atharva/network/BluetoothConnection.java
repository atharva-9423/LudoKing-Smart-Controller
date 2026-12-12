package app.ludo.atharva.network;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Classic Bluetooth RFCOMM Server for Controller communication when two devices
 * are paired/connected via Bluetooth. Uses the exact same newline-delimited JSON
 * protocol as LocalConnection.
 */
public class BluetoothConnection {

    private static final String TAG = "BluetoothConnection";
    public static final String SERVICE_NAME = "LudoKingController";
    public static final UUID SERVICE_UUID = UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66");

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Set<BtClientHandler> clients = Collections.synchronizedSet(new HashSet<>());
    private volatile boolean isRunning = false;
    private volatile BluetoothServerSocket serverSocket;
    private volatile LocalConnection.Listener listener;

    public void setListener(LocalConnection.Listener listener) {
        this.listener = listener;
    }

    public static boolean hasBluetoothConnectPermission(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    @SuppressLint("MissingPermission")
    public synchronized void start(Context context) {
        if (isRunning) return;
        if (!hasBluetoothConnectPermission(context)) {
            Log.d(TAG, "[BT] BLUETOOTH_CONNECT permission not granted; BT host skipped");
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            Log.d(TAG, "[BT] Bluetooth adapter unavailable or disabled");
            return;
        }
        isRunning = true;
        executor.execute(() -> {
            try {
                try {
                    serverSocket = adapter.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID);
                } catch (Exception ignored) {
                    serverSocket = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID);
                }
                Log.d(TAG, "[BT] Bluetooth RFCOMM server started");
                while (isRunning && serverSocket != null) {
                    BluetoothSocket socket = serverSocket.accept();
                    if (socket != null) {
                        BtClientHandler handler = new BtClientHandler(socket);
                        clients.add(handler);
                        executor.execute(handler);
                    }
                }
            } catch (Exception e) {
                if (isRunning) {
                    Log.d(TAG, "[BT] Server accept stopped: " + e.getMessage());
                }
            } finally {
                isRunning = false;
            }
        });
    }

    public synchronized void stop() {
        isRunning = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (Exception ignored) {
        }
        serverSocket = null;
        synchronized (clients) {
            for (BtClientHandler c : clients) {
                c.close();
            }
            clients.clear();
        }
    }

    public boolean isServerRunning() {
        return isRunning;
    }

    public boolean hasConnectedClients() {
        synchronized (clients) {
            for (BtClientHandler c : clients) {
                if (c.isConnected()) return true;
            }
        }
        return false;
    }

    public void broadcastEvent(String eventJson) {
        synchronized (clients) {
            for (BtClientHandler c : clients) {
                c.send(eventJson);
            }
        }
    }

    private class BtClientHandler implements Runnable {
        private final BluetoothSocket socket;
        private PrintWriter out;
        private BufferedReader in;
        private volatile boolean connected = true;

        BtClientHandler(BluetoothSocket socket) {
            this.socket = socket;
        }

        boolean isConnected() {
            return connected && socket != null && socket.isConnected();
        }

        @SuppressLint("MissingPermission")
        @Override
        public void run() {
            String remoteAddr = "bluetooth";
            try {
                if (socket.getRemoteDevice() != null && socket.getRemoteDevice().getAddress() != null) {
                    remoteAddr = socket.getRemoteDevice().getAddress();
                }
                out = new PrintWriter(
                        new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8)),
                        true);
                in = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                if (listener != null) {
                    listener.onClientConnected("BT:" + remoteAddr);
                }
                String line;
                while (connected && (line = in.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    try {
                        JSONObject json = new JSONObject(line);
                        if (listener != null) {
                            listener.onCommandReceived(json);
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception e) {
                Log.d(TAG, "[BT] Client disconnected: " + e.getMessage());
            } finally {
                close();
                clients.remove(this);
                if (listener != null) {
                    listener.onClientDisconnected("BT:" + remoteAddr);
                }
            }
        }

        void send(String msg) {
            if (!connected || out == null) return;
            executor.execute(() -> {
                try {
                    out.println(msg);
                    out.flush();
                } catch (Exception ignored) {
                }
            });
        }

        void close() {
            connected = false;
            try {
                if (in != null) in.close();
                if (out != null) out.close();
                if (socket != null) socket.close();
            } catch (Exception ignored) {
            }
        }
    }
}
