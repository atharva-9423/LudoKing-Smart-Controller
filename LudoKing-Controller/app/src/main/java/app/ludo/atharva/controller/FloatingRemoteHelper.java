package app.ludo.atharva.controller;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.view.ViewCompat;

import org.json.JSONObject;

import java.util.List;

import app.ludo.atharva.R;
import app.ludo.atharva.network.BluetoothConnection;
import app.ludo.atharva.network.BluetoothControllerClient;
import app.ludo.atharva.network.ControllerClient;
import app.ludo.atharva.network.GameDiscovery;
import app.ludo.atharva.network.NetworkUtils;
import app.ludo.atharva.protocol.Commands;
import app.ludo.atharva.protocol.Events;

/**
 * Attaches an in-app draggable Floating Remote Icon and full Remote Control Page
 * onto any Activity (HomeActivity or MainActivity) inside the unified Ludo app.
 */
public class FloatingRemoteHelper {

    private static final String PREFS = "ludo_floating_remote_ui";
    private static final String KEY_POS_X_PCT = "pos_x_pct";
    private static final String KEY_POS_Y_PCT = "pos_y_pct";
    private static final String KEY_LAST_HOST = "wifi_last_host";
    private static final String KEY_LAST_PORT = "wifi_last_port";
    private static final long KEEP_ALIVE_MS = 4000L;

    private final AppCompatActivity activity;
    private final RemoteControllerHub hub;
    private final SharedPreferences prefs;

    private FrameLayout rootContent;
    private View floatingContainer;
    private View floatingBtn;
    private TextView tvFloatingBadge;
    private View remotePageOverlay;

    private TextView tvStatusBadge, tvTurn, tvDice, tvFixedBadge, tvHostInfo, tvGameHint, tvBtHint;
    private View viewConnectedDot;
    private LinearLayout layoutHostInfo, layoutWifiControls, layoutBtControls, layoutBtDeviceList;
    private EditText etIp, etPort, etPin;
    private Button btnBack, btnClose, btnModeLocal, btnModeWifi, btnModeBt;
    private Button btnAutoConnect, btnConnect, btnDisconnect, btnBtScan, btnBtDisconnect;
    private String connectedBtAddress = null;
    private Button[] diceButtons;
    private Button btnRoll;
    private Button btnPause, btnResume, btnSkip, btnReset, btnAutoMove;
    private Button btnLoserNone, btnLoserRed, btnLoserGreen, btnLoserYellow, btnLoserBlue;

    private enum RemoteMode { LOCAL, WIFI, BLUETOOTH }

    private boolean isOpen = false;
    private RemoteMode mode = RemoteMode.LOCAL;
    private static final int REQ_BT_PERMS = 9104;

    // Wi-Fi & Bluetooth remote state (when controlling another device)
    private final ControllerClient wifiClient = new ControllerClient();
    private final BluetoothControllerClient btClient = new BluetoothControllerClient();
    private final GameDiscovery wifiDiscovery = new GameDiscovery();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Integer wifiFixedDice = null;
    private int wifiSelectedPiece = 0;
    private boolean wifiAutoMove = false;
    private boolean wifiBannerVisible = true;
    private String wifiTargetLoser = null;
    private String wifiTurn = "\u2014";
    private int wifiDice = -1;
    private boolean wifiPaused = false;
    private String wifiStatusText = "Disconnected";
    private String wifiStatusColor = "#EF4444";
    private String btStatusText = "Disconnected";
    private String btStatusColor = "#EF4444";
    private String wifiBeaconPin = null;

    private final Runnable keepAliveRunnable = new Runnable() {
        @Override
        public void run() {
            if (mode == RemoteMode.WIFI && wifiClient.isPaired()) {
                wifiClient.sendKeepAlive();
            } else if (mode == RemoteMode.BLUETOOTH && btClient.isPaired()) {
                btClient.sendKeepAlive();
            }
            mainHandler.postDelayed(this, KEEP_ALIVE_MS);
        }
    };

    private final RemoteControllerHub.UiListener hubListener = new RemoteControllerHub.UiListener() {
        @Override
        public void onStateChanged(RemoteControllerHub.StateSnapshot snapshot) {
            renderUi(snapshot);
        }

        @Override
        public void onLogAdded(String line) {
            renderConsoleFromHub();
        }

        @Override
        public void onWinner(String winnerName, String color) {
            Toast.makeText(activity, "ðŸ† " + winnerName + " Won!", Toast.LENGTH_LONG).show();
        }
    };

    public FloatingRemoteHelper(AppCompatActivity activity) {
        this.activity = activity;
        this.hub = RemoteControllerHub.getInstance(activity);
        this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void attach() {
        rootContent = activity.findViewById(android.R.id.content);
        if (rootContent == null || remotePageOverlay != null) return;

        LayoutInflater inflater = LayoutInflater.from(activity);
        remotePageOverlay = inflater.inflate(R.layout.view_remote_page, rootContent, false);

        FrameLayout.LayoutParams pageLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        rootContent.addView(remotePageOverlay, pageLp);

        bindViews();
        setupRemotePageListeners();
        setupWifiClient();
        setupBtClient();

        hub.addListener(hubListener);
        renderConsoleFromHub();
        renderUi(hub.getSnapshot());
        mainHandler.post(keepAliveRunnable);
    }

    public void onResume() {
        if (rootContent != null && remotePageOverlay != null) {
            if (floatingContainer != null) {
                rootContent.post(() -> positionFloatingButton(false));
            }
            renderUi(hub.getSnapshot());
        }
    }

    public boolean isRemotePageOpen() {
        return isOpen;
    }

    public boolean handleBackPressed() {
        if (isOpen) {
            closeRemotePage();
            return true;
        }
        return false;
    }

    public void detach() {
        mainHandler.removeCallbacks(keepAliveRunnable);
        hub.removeListener(hubListener);
        wifiDiscovery.stop();
        wifiClient.disconnect();
        btClient.stopDeviceScan(activity);
        btClient.disconnect();
    }

    public void openRemotePage() {
        if (remotePageOverlay == null || isOpen) return;
        isOpen = true;
        remotePageOverlay.setVisibility(View.VISIBLE);
        remotePageOverlay.setAlpha(0f);
        remotePageOverlay.setTranslationY(40f);
        remotePageOverlay.animate().alpha(1f).translationY(0f).setDuration(180).start();
        if (floatingContainer != null) {
            floatingContainer.setVisibility(View.GONE);
        }
        renderUi(hub.getSnapshot());
        renderConsoleFromHub();
    }

    public void closeRemotePage() {
        if (remotePageOverlay == null || !isOpen) return;
        isOpen = false;
        remotePageOverlay.animate().alpha(0f).translationY(30f).setDuration(140).withEndAction(() -> {
            if (!isOpen && remotePageOverlay != null) {
                remotePageOverlay.setVisibility(View.GONE);
            }
        }).start();
        if (floatingContainer != null) {
            floatingContainer.setVisibility(View.VISIBLE);
        }
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ View binding â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    @SuppressLint("ClickableViewAccessibility")
    private void bindViews() {
        if (floatingContainer != null) {
            floatingBtn = floatingContainer.findViewById(R.id.floatingRemoteBtn);
            tvFloatingBadge = floatingContainer.findViewById(R.id.tvFloatingRemoteBadge);
        }

        btnBack = remotePageOverlay.findViewById(R.id.btnRemoteBack);
        btnClose = remotePageOverlay.findViewById(R.id.btnRemoteClose);
        tvStatusBadge = remotePageOverlay.findViewById(R.id.tvRemoteStatusBadge);
        viewConnectedDot = remotePageOverlay.findViewById(R.id.viewConnectedDot);

        btnModeLocal = remotePageOverlay.findViewById(R.id.btnModeLocal);
        btnModeWifi = remotePageOverlay.findViewById(R.id.btnModeWifi);
        btnModeBt = remotePageOverlay.findViewById(R.id.btnModeBt);

        layoutHostInfo = remotePageOverlay.findViewById(R.id.layoutHostInfo);
        layoutWifiControls = remotePageOverlay.findViewById(R.id.layoutWifiControls);
        layoutBtControls = remotePageOverlay.findViewById(R.id.layoutBtControls);
        layoutBtDeviceList = remotePageOverlay.findViewById(R.id.layoutBtDeviceList);
        tvHostInfo = remotePageOverlay.findViewById(R.id.tvRemoteHostInfo);
        tvGameHint = remotePageOverlay.findViewById(R.id.tvRemoteGameHint);
        tvBtHint = remotePageOverlay.findViewById(R.id.tvRemoteBtHint);

        etIp = remotePageOverlay.findViewById(R.id.etRemoteIp);
        etPort = remotePageOverlay.findViewById(R.id.etRemotePort);
        etPin = remotePageOverlay.findViewById(R.id.etRemotePin);
        btnAutoConnect = remotePageOverlay.findViewById(R.id.btnRemoteAutoConnect);
        btnConnect = remotePageOverlay.findViewById(R.id.btnRemoteConnect);
        btnDisconnect = remotePageOverlay.findViewById(R.id.btnRemoteDisconnect);
        btnBtScan = remotePageOverlay.findViewById(R.id.btnRemoteBtScan);
        btnBtDisconnect = remotePageOverlay.findViewById(R.id.btnRemoteBtDisconnect);

        tvTurn = remotePageOverlay.findViewById(R.id.tvRemoteTurn);
        tvDice = remotePageOverlay.findViewById(R.id.tvRemoteDice);
        tvFixedBadge = remotePageOverlay.findViewById(R.id.tvRemoteFixedBadge);

        diceButtons = new Button[]{
                remotePageOverlay.findViewById(R.id.btnRemoteDice1),
                remotePageOverlay.findViewById(R.id.btnRemoteDice2),
                remotePageOverlay.findViewById(R.id.btnRemoteDice3),
                remotePageOverlay.findViewById(R.id.btnRemoteDice4),
                remotePageOverlay.findViewById(R.id.btnRemoteDice5),
                remotePageOverlay.findViewById(R.id.btnRemoteDice6)
        };
        btnRoll = remotePageOverlay.findViewById(R.id.btnRemoteRoll);

        btnLoserNone = remotePageOverlay.findViewById(R.id.btnLoserNone);
        btnLoserRed = remotePageOverlay.findViewById(R.id.btnLoserRed);
        btnLoserGreen = remotePageOverlay.findViewById(R.id.btnLoserGreen);
        btnLoserYellow = remotePageOverlay.findViewById(R.id.btnLoserYellow);
        btnLoserBlue = remotePageOverlay.findViewById(R.id.btnLoserBlue);

        btnPause = remotePageOverlay.findViewById(R.id.btnRemotePause);
        btnResume = remotePageOverlay.findViewById(R.id.btnRemoteResume);
        btnSkip = remotePageOverlay.findViewById(R.id.btnRemoteSkip);
        btnReset = remotePageOverlay.findViewById(R.id.btnRemoteReset);

        btnAutoMove = remotePageOverlay.findViewById(R.id.btnRemoteAutoMove);

        String savedHost = prefs.getString(KEY_LAST_HOST, "");
        int savedPort = prefs.getInt(KEY_LAST_PORT, 8080);
        if (!savedHost.isEmpty()) etIp.setText(savedHost);
        etPort.setText(String.valueOf(savedPort));
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ Floating icon drag + tap â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    @SuppressLint("ClickableViewAccessibility")
    private void setupFloatingDragAndClick() {
        final int touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        floatingBtn.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private float startTransX, startTransY;
            private boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startTransX = floatingContainer.getTranslationX();
                        startTransY = floatingContainer.getTranslationY();
                        dragging = false;
                        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                            dragging = true;
                        }
                        if (dragging) {
                            applyClampedPosition(startTransX + dx, startTransY + dy);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(100).start();
                        if (dragging) {
                            saveCurrentPosition();
                        } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                            openRemotePage();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void positionFloatingButton(boolean reset) {
        if (rootContent == null || floatingContainer == null) return;
        int parentW = rootContent.getWidth();
        int parentH = rootContent.getHeight();
        int btnW = floatingContainer.getWidth();
        int btnH = floatingContainer.getHeight();
        if (parentW <= 0 || parentH <= 0 || btnW <= 0 || btnH <= 0) return;

        float xPct = reset ? -1f : prefs.getFloat(KEY_POS_X_PCT, -1f);
        float yPct = reset ? -1f : prefs.getFloat(KEY_POS_Y_PCT, -1f);
        float tx;
        float ty;
        if (xPct >= 0f && yPct >= 0f) {
            tx = xPct * (parentW - btnW);
            ty = yPct * (parentH - btnH);
        } else {
            float margin = activity.getResources().getDisplayMetrics().density * 12f;
            tx = parentW - btnW - margin;
            // Below the centered square board (~76% height) so dice & pieces remain clear
            ty = (parentH - btnH) * 0.76f;
        }
        applyClampedPosition(tx, ty);
    }

    private void applyClampedPosition(float x, float y) {
        int parentW = rootContent.getWidth();
        int parentH = rootContent.getHeight();
        int btnW = floatingContainer.getWidth();
        int btnH = floatingContainer.getHeight();
        if (parentW <= 0 || parentH <= 0) return;

        float pad = activity.getResources().getDisplayMetrics().density * 6f;
        float maxX = Math.max(pad, parentW - btnW - pad);
        float maxY = Math.max(pad, parentH - btnH - pad);
        floatingContainer.setTranslationX(Math.max(pad, Math.min(maxX, x)));
        floatingContainer.setTranslationY(Math.max(pad, Math.min(maxY, y)));
    }

    private void saveCurrentPosition() {
        int parentW = rootContent.getWidth();
        int parentH = rootContent.getHeight();
        int btnW = floatingContainer.getWidth();
        int btnH = floatingContainer.getHeight();
        if (parentW <= btnW || parentH <= btnH) return;
        float xPct = floatingContainer.getTranslationX() / (float) (parentW - btnW);
        float yPct = floatingContainer.getTranslationY() / (float) (parentH - btnH);
        prefs.edit()
                .putFloat(KEY_POS_X_PCT, Math.max(0f, Math.min(1f, xPct)))
                .putFloat(KEY_POS_Y_PCT, Math.max(0f, Math.min(1f, yPct)))
                .apply();
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ Remote page actions â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    private void setupRemotePageListeners() {
        btnBack.setOnClickListener(v -> closeRemotePage());
        btnClose.setOnClickListener(v -> closeRemotePage());

        btnModeLocal.setOnClickListener(v -> {
            mode = RemoteMode.LOCAL;
            renderUi(hub.getSnapshot());
        });

        btnModeWifi.setOnClickListener(v -> {
            mode = RemoteMode.WIFI;
            renderUi(hub.getSnapshot());
            if (!wifiClient.isPaired() && !wifiDiscovery.isRunning()) {
                startWifiDiscovery();
            }
        });

        btnModeBt.setOnClickListener(v -> {
            mode = RemoteMode.BLUETOOTH;
            renderUi(hub.getSnapshot());
            refreshBtDevicesAndScan(false);
        });

        // Clear fixed dice lock directly by tapping the badge
        tvFixedBadge.setOnClickListener(v -> {
            if (isExternalMode()) {
                wifiFixedDice = null;
                sendWifiFixedDice(null);
            } else {
                hub.setFixedDice(null);
            }
            renderUi(hub.getSnapshot());
        });

        for (int i = 0; i < diceButtons.length; i++) {
            final int val = i + 1;
            diceButtons[i].setOnClickListener(v -> {
                if (isExternalMode()) {
                    wifiFixedDice = (wifiFixedDice != null && wifiFixedDice == val) ? null : val;
                    sendWifiFixedDice(wifiFixedDice);
                } else {
                    hub.toggleFixedDice(val);
                }
                renderUi(hub.getSnapshot());
            });
        }

        // Target loser selection (NONE, RED, GREEN, YELLOW, BLUE)
        View.OnClickListener loserClick = v -> {
            String color = null;
            int id = v.getId();
            if (id == R.id.btnLoserRed) color = "RED";
            else if (id == R.id.btnLoserGreen) color = "GREEN";
            else if (id == R.id.btnLoserYellow) color = "YELLOW";
            else if (id == R.id.btnLoserBlue) color = "BLUE";

            if (isExternalMode()) {
                wifiTargetLoser = color;
                sendExternalLoser(color);
            } else {
                hub.setTargetLoser(color);
            }
            renderUi(hub.getSnapshot());
        };
        btnLoserNone.setOnClickListener(loserClick);
        btnLoserRed.setOnClickListener(loserClick);
        btnLoserGreen.setOnClickListener(loserClick);
        btnLoserYellow.setOnClickListener(loserClick);
        btnLoserBlue.setOnClickListener(loserClick);

        btnRoll.setOnClickListener(v -> performRoll(false));

        btnPause.setOnClickListener(v -> {
            if (isExternalMode()) sendExternalCommand(Commands.PAUSE_GAME, null);
            else if (!hub.pauseGame()) Toast.makeText(activity, "Start a match first", Toast.LENGTH_SHORT).show();
        });

        btnResume.setOnClickListener(v -> {
            if (isExternalMode()) sendExternalCommand(Commands.RESUME_GAME, null);
            else if (!hub.resumeGame()) Toast.makeText(activity, "Start a match first", Toast.LENGTH_SHORT).show();
        });

        btnSkip.setOnClickListener(v -> {
            if (isExternalMode()) sendExternalCommand(Commands.SKIP_TURN, null);
            else if (!hub.skipTurn()) Toast.makeText(activity, "Start a match first", Toast.LENGTH_SHORT).show();
        });

        btnReset.setOnClickListener(v -> {
            if (isExternalMode()) {
                sendExternalCommand(Commands.RESET_BOARD, null);
            } else if (hub.resetBoard()) {
                closeRemotePage();
            } else {
                Toast.makeText(activity, "Start a match first", Toast.LENGTH_SHORT).show();
            }
        });

        btnAutoMove.setOnClickListener(v -> {
            if (isExternalMode()) {
                wifiAutoMove = !wifiAutoMove;
                sendWifiAutoMove(wifiAutoMove);
                hub.addLog("[" + mode.name() + "] Auto-Move " + (wifiAutoMove ? "ON" : "OFF"));
                renderUi(hub.getSnapshot());
            } else {
                hub.toggleAutoMove();
            }
        });

        btnAutoConnect.setOnClickListener(v -> startWifiDiscovery());

        btnConnect.setOnClickListener(v -> {
            String ip = etIp.getText().toString().trim();
            String portStr = etPort.getText().toString().trim();
            String pin = etPin.getText().toString().trim();
            if (ip.isEmpty()) {
                Toast.makeText(activity, "Enter the other phone's IP or tap Auto Find", Toast.LENGTH_SHORT).show();
                return;
            }
            int port = 8080;
            try {
                port = Integer.parseInt(portStr);
            } catch (Exception ignored) {
            }
            wifiDiscovery.stop();
            wifiClient.setAutoReconnect(true);
            wifiStatusText = "CONNECTING\u2026";
            wifiStatusColor = "#F59E0B";
            hub.addLog("[WIFI] Connecting to " + ip + ":" + port + "\u2026");
            wifiClient.connect(ip, port, pin);
            renderUi(hub.getSnapshot());
        });

        btnDisconnect.setOnClickListener(v -> {
            wifiDiscovery.stop();
            wifiClient.setAutoReconnect(false);
            wifiClient.disconnect();
            wifiStatusText = "DISCONNECTED";
            wifiStatusColor = "#EF4444";
            renderUi(hub.getSnapshot());
        });

        btnBtScan.setOnClickListener(v -> refreshBtDevicesAndScan(true));

        btnBtDisconnect.setOnClickListener(v -> {
            btClient.stopDeviceScan(activity);
            btClient.disconnect();
            connectedBtAddress = null;
            btStatusText = "Disconnected";
            btStatusColor = "#EF4444";
            renderBtDeviceList(btClient.getPairedDevices(activity));
            renderUi(hub.getSnapshot());
        });
    }

    private boolean isExternalMode() {
        return mode == RemoteMode.WIFI || mode == RemoteMode.BLUETOOTH;
    }

    private boolean isExternalPaired() {
        if (mode == RemoteMode.WIFI) return wifiClient.isPaired();
        if (mode == RemoteMode.BLUETOOTH) return btClient.isPaired();
        return false;
    }

    private void sendExternalCommand(String command, JSONObject params) {
        if (mode == RemoteMode.BLUETOOTH) {
            btClient.sendCommand(command, params);
        } else if (mode == RemoteMode.WIFI) {
            wifiClient.sendCommand(command, params);
        }
    }

    private void performRoll(boolean returnToBoard) {
        if (isExternalMode()) {
            try {
                JSONObject params = new JSONObject();
                if (wifiFixedDice != null) {
                    params.put(Commands.FIELD_VALUE, wifiFixedDice);
                }
                sendExternalCommand(Commands.ROLL_DICE, params);
            } catch (Exception ignored) {
            }
            return;
        }
        if (!hub.rollDice()) {
            Toast.makeText(activity, "Start a match first to roll the dice", Toast.LENGTH_SHORT).show();
            return;
        }
        if (returnToBoard) {
            closeRemotePage();
        }
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ Wi-Fi Remote Client â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    private void setupWifiClient() {
        wifiClient.setListener(new ControllerClient.Listener() {
            @Override
            public void onConnected() {
                wifiStatusText = "PAIRING\u2026";
                wifiStatusColor = "#F59E0B";
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onDisconnected(String reason) {
                wifiStatusText = wifiClient.isAutoReconnectEnabled() ? "RECONNECTING\u2026" : "DISCONNECTED";
                wifiStatusColor = wifiClient.isAutoReconnectEnabled() ? "#F59E0B" : "#EF4444";
                hub.addLog(reason);
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onPairSuccess(String token) {
                wifiStatusText = "WI-FI LIVE";
                wifiStatusColor = "#10B981";
                hub.addLog("[WIFI] Paired with remote game!");
                sendWifiAutoMove(wifiAutoMove);
                sendWifiBanner(wifiBannerVisible);
                String host = wifiClient.getHost();
                int port = 8080;
                try {
                    port = Integer.parseInt(etPort.getText().toString().trim());
                } catch (Exception ignored) {
                }
                if (host != null && !host.isEmpty()) {
                    etIp.setText(host);
                    prefs.edit().putString(KEY_LAST_HOST, host).putInt(KEY_LAST_PORT, port).apply();
                }
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onPairFailed(String message) {
                hub.addLog("[WIFI] " + message);
                if (wifiBeaconPin != null && wifiClient.getHost() != null) {
                    int port = 8080;
                    try {
                        port = Integer.parseInt(etPort.getText().toString().trim());
                    } catch (Exception ignored) {
                    }
                    String pin = wifiBeaconPin;
                    wifiBeaconPin = null;
                    wifiClient.connect(wifiClient.getHost(), port, pin);
                } else {
                    wifiStatusText = "PAIR FAILED";
                    wifiStatusColor = "#EF4444";
                    renderUi(hub.getSnapshot());
                }
            }

            @Override
            public void onEventReceived(String event, JSONObject payload) {
                handleWifiEvent(event, payload);
            }

            @Override
            public void onLog(String log) {
                hub.addLog(log);
            }
        });
    }

    private void startWifiDiscovery() {
        wifiDiscovery.stop();
        wifiStatusText = "SEARCHING\u2026";
        wifiStatusColor = "#F59E0B";
        renderUi(hub.getSnapshot());
        wifiDiscovery.start(new GameDiscovery.Listener() {
            @Override
            public void onGameFound(String host, int port, String pin, boolean autoPair) {
                activity.runOnUiThread(() -> {
                    wifiBeaconPin = (pin == null || pin.trim().isEmpty()) ? wifiBeaconPin : pin;
                    etIp.setText(host);
                    etPort.setText(String.valueOf(port));
                    wifiClient.setAutoReconnect(true);
                    wifiClient.connect(host, port, autoPair ? Commands.AUTO_PIN : (pin == null ? "" : pin));
                    renderUi(hub.getSnapshot());
                });
            }

            @Override
            public void onLog(String message) {
                activity.runOnUiThread(() -> hub.addLog(message));
            }
        });
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ Bluetooth Remote Client â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    private void setupBtClient() {
        btClient.setListener(new ControllerClient.Listener() {
            @Override
            public void onConnected() {
                btStatusText = "PAIRING\u2026";
                btStatusColor = "#F59E0B";
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onDisconnected(String reason) {
                btStatusText = "Disconnected";
                btStatusColor = "#EF4444";
                connectedBtAddress = null;
                if (tvBtHint != null) tvBtHint.setText(reason != null ? reason : "Disconnected.");
                renderBtDeviceList(btClient.getPairedDevices(activity));
                hub.addLog(reason);
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onPairSuccess(String token) {
                btStatusText = "Connected";
                btStatusColor = "#22C55E";
                if (tvBtHint != null) tvBtHint.setText("Bluetooth connected!");
                renderBtDeviceList(btClient.getPairedDevices(activity));
                hub.addLog("[BT] Paired with remote game via Bluetooth!");
                sendWifiAutoMove(wifiAutoMove);
                sendWifiBanner(wifiBannerVisible);
                if (wifiTargetLoser != null) {
                    sendExternalLoser(wifiTargetLoser);
                }
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onPairFailed(String message) {
                btStatusText = "Pair Failed";
                btStatusColor = "#EF4444";
                connectedBtAddress = null;
                if (tvBtHint != null) tvBtHint.setText(message != null ? message : "Pair failed.");
                renderBtDeviceList(btClient.getPairedDevices(activity));
                hub.addLog("[BT] " + message);
                renderUi(hub.getSnapshot());
            }

            @Override
            public void onEventReceived(String event, JSONObject payload) {
                handleWifiEvent(event, payload);
            }

            @Override
            public void onLog(String log) {
                hub.addLog(log);
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void refreshBtDevicesAndScan(boolean scanNearby) {
        if (!BluetoothConnection.hasBluetoothConnectPermission(activity)
                || (scanNearby && !BluetoothControllerClient.hasBluetoothScanPermission(activity))) {
            requestBtPermissions();
            if (tvBtHint != null) {
                tvBtHint.setText("Allow Bluetooth permission, then tap Scan.");
            }
            return;
        }
        // Ensure local Bluetooth RFCOMM server is also running if user just granted permission
        app.ludo.atharva.network.ConnectionManager cm = app.ludo.atharva.network.ConnectionManager.getInstance(activity);
        if (cm != null) {
            cm.startIfEnabled();
        }

        List<BluetoothDevice> paired = btClient.getPairedDevices(activity);
        renderBtDeviceList(paired);
        if (!scanNearby) {
            if (tvBtHint != null) {
                tvBtHint.setText(paired.isEmpty()
                        ? "No paired devices yet. Tap Scan to find nearby devices."
                        : "Tap a device below to connect, or tap Scan.");
            }
            return;
        }

        if (tvBtHint != null) tvBtHint.setText("Scanning for nearby Bluetooth devices…");
        btClient.startDeviceScan(activity, new BluetoothControllerClient.DeviceScanListener() {
            @Override
            public void onDeviceListUpdated(List<BluetoothDevice> devices) {
                renderBtDeviceList(devices);
            }

            @Override
            public void onScanFinished(String message) {
                if (tvBtHint != null) tvBtHint.setText(message);
            }
        });
    }

    private void requestBtPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.requestPermissions(
                    activity,
                    new String[]{Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN},
                    REQ_BT_PERMS);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ActivityCompat.requestPermissions(
                    activity,
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                    REQ_BT_PERMS);
        }
        Toast.makeText(activity, "Allow Bluetooth permission and tap Scan", Toast.LENGTH_SHORT).show();
    }

    @SuppressLint("MissingPermission")
    private void renderBtDeviceList(List<BluetoothDevice> devices) {
        if (layoutBtDeviceList == null) return;
        layoutBtDeviceList.removeAllViews();
        if (devices == null || devices.isEmpty()) {
            return;
        }
        float density = activity.getResources().getDisplayMetrics().density;
        for (BluetoothDevice dev : devices) {
            String name = dev.getName();
            if (name == null || name.trim().isEmpty()) name = "Bluetooth Device";
            String addr = dev.getAddress() != null ? dev.getAddress() : "";
            boolean isConnectedHere = btClient.isPaired() && addr.equalsIgnoreCase(connectedBtAddress);
            boolean isConnectingHere = !btClient.isPaired() && addr.equalsIgnoreCase(connectedBtAddress);
            boolean isBonded = dev.getBondState() == BluetoothDevice.BOND_BONDED;
            String tag = isConnectedHere ? "Connected" : (isConnectingHere ? "Connecting…" : (isBonded ? "Paired" : "Nearby"));

            androidx.appcompat.widget.AppCompatButton rowBtn = new androidx.appcompat.widget.AppCompatButton(activity);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Math.round(6 * density);
            rowBtn.setLayoutParams(lp);
            rowBtn.setAllCaps(false);
            rowBtn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            rowBtn.setPadding(Math.round(14 * density), Math.round(10 * density),
                    Math.round(14 * density), Math.round(10 * density));
            rowBtn.setMinHeight(Math.round(44 * density));
            rowBtn.setBackgroundResource(R.drawable.bg_remote_pill);
            tint(rowBtn, isConnectedHere ? "#059669" : (isConnectingHere ? "#B45309" : "#252833"));
            rowBtn.setTextColor(Color.WHITE);
            rowBtn.setTextSize(12f);
            rowBtn.setText(name + "  (" + tag + ")\n" + addr);
            rowBtn.setOnClickListener(v -> connectToBtDevice(dev));
            layoutBtDeviceList.addView(rowBtn);
        }
    }

    @SuppressLint("MissingPermission")
    private void connectToBtDevice(BluetoothDevice device) {
        if (!BluetoothConnection.hasBluetoothConnectPermission(activity)) {
            requestBtPermissions();
            return;
        }
        connectedBtAddress = device.getAddress();
        btStatusText = "Pairing…";
        btStatusColor = "#F59E0B";
        String label = device.getName() != null ? device.getName() : device.getAddress();
        if (tvBtHint != null) tvBtHint.setText("Connecting to " + label + "…");
        renderBtDeviceList(btClient.getPairedDevices(activity));
        renderUi(hub.getSnapshot());
        btClient.connectToDevice(activity, device, Commands.AUTO_PIN);
    }

    private void handleWifiEvent(String event, JSONObject payload) {
        if (Events.TURN_CHANGED.equals(event)) {
            wifiTurn = payload.optString(Events.FIELD_TURN, "RED").toUpperCase();
        } else if (Events.DICE_ROLLED.equals(event)) {
            int d = payload.optInt(Events.FIELD_DICE, 0);
            if (d > 0) wifiDice = d;
        } else if (Events.GAME_PAUSED.equals(event)) {
            wifiPaused = true;
            if (wifiClient.isPaired()) {
                wifiStatusText = "PAUSED";
                wifiStatusColor = "#F59E0B";
            }
            if (btClient.isPaired()) {
                btStatusText = "PAUSED";
                btStatusColor = "#F59E0B";
            }
        } else if (Events.GAME_RESUMED.equals(event)) {
            wifiPaused = false;
            if (wifiClient.isPaired()) {
                wifiStatusText = "WI-FI LIVE";
                wifiStatusColor = "#10B981";
            }
            if (btClient.isPaired()) {
                btStatusText = "BT LIVE";
                btStatusColor = "#10B981";
            }
        } else if (Events.PLAYER_WON.equals(event)) {
            String winner = payload.optString(Events.FIELD_WINNER, "");
            if (winner.isEmpty()) winner = payload.optString(Events.FIELD_TURN, "Player");
            Toast.makeText(activity, "ðŸ† " + winner + " Won!", Toast.LENGTH_LONG).show();
        } else if (Events.STATE_UPDATE.equals(event)) {
            JSONObject s = payload.optJSONObject(Events.FIELD_STATE);
            if (s != null) {
                wifiTurn = s.optString("turn", "\u2014").toUpperCase();
                wifiDice = s.optInt("dice", -1);
                boolean fixed = s.optBoolean("fixedDice", false);
                int fv = s.optInt("fixedValue", 0);
                wifiFixedDice = (fixed && fv >= 1 && fv <= 6) ? fv : null;
                wifiPaused = s.optBoolean("paused", false);
                if (wifiPaused) {
                    if (wifiClient.isPaired()) {
                        wifiStatusText = "PAUSED";
                        wifiStatusColor = "#F59E0B";
                    }
                    if (btClient.isPaired()) {
                        btStatusText = "PAUSED";
                        btStatusColor = "#F59E0B";
                    }
                } else {
                    if (wifiClient.isPaired()) {
                        wifiStatusText = "WI-FI LIVE";
                        wifiStatusColor = "#10B981";
                    }
                    if (btClient.isPaired()) {
                        btStatusText = "BT LIVE";
                        btStatusColor = "#10B981";
                    }
                }
                if (s.has("autoMove")) wifiAutoMove = s.optBoolean("autoMove", false);
                if (s.has("bannerVisible")) wifiBannerVisible = s.optBoolean("bannerVisible", true);
                if (s.has("loser")) {
                    String l = s.optString("loser", "");
                    wifiTargetLoser = l.isEmpty() ? null : l.toUpperCase();
                }
            }
        }
        renderUi(hub.getSnapshot());
    }

    private void sendWifiFixedDice(Integer val) {
        try {
            JSONObject p = new JSONObject();
            p.put(Commands.FIELD_VALUE, val == null ? 0 : val);
            sendExternalCommand(Commands.SET_FIXED_DICE, p);
        } catch (Exception ignored) {
        }
    }

    private void sendWifiAutoMove(boolean enabled) {
        try {
            JSONObject p = new JSONObject();
            p.put("enabled", enabled);
            sendExternalCommand(Commands.SET_AUTO_MOVE, p);
        } catch (Exception ignored) {
        }
    }

    private void sendWifiBanner(boolean visible) {
        try {
            JSONObject p = new JSONObject();
            p.put("visible", visible);
            sendExternalCommand(Commands.SET_BANNER_VISIBLE, p);
        } catch (Exception ignored) {
        }
    }

    private void sendExternalLoser(String loserColor) {
        try {
            JSONObject p = new JSONObject();
            p.put(Commands.FIELD_LOSER, loserColor == null ? "" : loserColor);
            sendExternalCommand(Commands.SET_LOSER, p);
        } catch (Exception ignored) {
        }
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ UI Rendering â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    private void renderUi(RemoteControllerHub.StateSnapshot s) {
        if (floatingContainer != null && tvFloatingBadge != null) {
            // Floating badge reflects local fixed dice or auto-move status right on the icon
            if (s.fixedDice != null) {
                tvFloatingBadge.setVisibility(View.VISIBLE);
                tvFloatingBadge.setText(String.valueOf(s.fixedDice));
                tint(tvFloatingBadge, "#10B981");
            } else if (s.autoMoveEnabled) {
                tvFloatingBadge.setVisibility(View.VISIBLE);
                tvFloatingBadge.setText("AUTO");
                tint(tvFloatingBadge, "#2563EB");
            } else {
                tvFloatingBadge.setVisibility(View.GONE);
            }
        }

        if (remotePageOverlay == null) return;

        // Mode tabs
        boolean isLocal = mode == RemoteMode.LOCAL;
        boolean isWifi = mode == RemoteMode.WIFI;
        boolean isBt = mode == RemoteMode.BLUETOOTH;

        tint(btnModeLocal, isLocal ? "#323644" : "#1E2129");
        btnModeLocal.setTextColor(Color.parseColor(isLocal ? "#FFFFFF" : "#9CA3AF"));
        tint(btnModeWifi, isWifi ? "#323644" : "#1E2129");
        btnModeWifi.setTextColor(Color.parseColor(isWifi ? "#FFFFFF" : "#9CA3AF"));
        tint(btnModeBt, isBt ? "#323644" : "#1E2129");
        btnModeBt.setTextColor(Color.parseColor(isBt ? "#FFFFFF" : "#9CA3AF"));

        // Always show this device's IP so another device can connect anytime
        layoutHostInfo.setVisibility(View.VISIBLE);
        layoutWifiControls.setVisibility(isWifi ? View.VISIBLE : View.GONE);
        layoutBtControls.setVisibility(isBt ? View.VISIBLE : View.GONE);

        String liveIp = NetworkUtils.getLocalIpAddress();
        String deviceIp = (liveIp != null && !liveIp.isEmpty() && !"127.0.0.1".equals(liveIp) && !"0.0.0.0".equals(liveIp))
                ? liveIp
                : ((s.hostIp != null && !s.hostIp.isEmpty() && !"0.0.0.0".equals(s.hostIp)) ? s.hostIp : "127.0.0.1");
        if (s.hostServerRunning) {
            tvHostInfo.setText(deviceIp + ":" + s.hostPort + "  •  PIN " + s.hostPin);
        } else {
            tvHostInfo.setText(deviceIp + ":8080");
        }

        final boolean external = isExternalMode();
        final Integer activeFixed = external ? wifiFixedDice : s.fixedDice;
        final String activeTurn = external ? wifiTurn : s.currentTurn;
        final int activeDice = external ? wifiDice : s.currentDice;
        final boolean activeAuto = external ? wifiAutoMove : s.autoMoveEnabled;
        final String activeLoser = external ? wifiTargetLoser : s.targetLoser;
        final boolean controlsLive = external ? isExternalPaired() : s.gameActive;

        String statusLabel;
        String dotColorHex;
        if (isLocal) {
            if (s.externalClientConnected) {
                statusLabel = "Connected";
                dotColorHex = "#22C55E";
                tvGameHint.setText("EXT + LOCAL");
                tvGameHint.setTextColor(Color.parseColor("#4ADE80"));
            } else if (s.gameActive) {
                statusLabel = s.paused ? "Paused" : "Connected";
                dotColorHex = s.paused ? "#F59E0B" : "#22C55E";
                tvGameHint.setText("IN-APP");
                tvGameHint.setTextColor(Color.parseColor("#4ADE80"));
            } else {
                statusLabel = "Ready";
                dotColorHex = "#60A5FA";
                tvGameHint.setText("LOBBY");
                tvGameHint.setTextColor(Color.parseColor("#9CA3AF"));
            }
        } else if (isWifi) {
            if (wifiClient.isPaired()) {
                statusLabel = wifiPaused ? "Paused" : "Connected";
                dotColorHex = wifiPaused ? "#F59E0B" : "#22C55E";
            } else {
                statusLabel = wifiStatusText;
                dotColorHex = wifiStatusColor;
            }
            tvGameHint.setText(wifiClient.isPaired() ? "WI-FI LIVE" : "WI-FI");
            tvGameHint.setTextColor(Color.parseColor(wifiClient.isPaired() ? "#4ADE80" : "#9CA3AF"));
        } else {
            if (btClient.isPaired()) {
                statusLabel = wifiPaused ? "Paused" : "Connected";
                dotColorHex = wifiPaused ? "#F59E0B" : "#22C55E";
            } else {
                statusLabel = btStatusText;
                dotColorHex = btStatusColor;
            }
            tvGameHint.setText(btClient.isPaired() ? "BT LIVE" : "BLUETOOTH");
            tvGameHint.setTextColor(Color.parseColor(btClient.isPaired() ? "#4ADE80" : "#9CA3AF"));
        }
        tvStatusBadge.setText(statusLabel);
        if (viewConnectedDot != null) {
            tint(viewConnectedDot, dotColorHex);
        }

        // Highlight target loser pills on the lavender bento card
        boolean loserRed = "RED".equalsIgnoreCase(activeLoser);
        boolean loserGreen = "GREEN".equalsIgnoreCase(activeLoser);
        boolean loserYellow = "YELLOW".equalsIgnoreCase(activeLoser);
        boolean loserBlue = "BLUE".equalsIgnoreCase(activeLoser);
        boolean loserNone = !loserRed && !loserGreen && !loserYellow && !loserBlue;

        tint(btnLoserNone, loserNone ? "#111318" : "#BFA0F5");
        btnLoserNone.setTextColor(Color.parseColor(loserNone ? "#FFFFFF" : "#1F2937"));
        tint(btnLoserRed, loserRed ? "#DC2626" : "#BFA0F5");
        btnLoserRed.setTextColor(Color.parseColor(loserRed ? "#FFFFFF" : "#1F2937"));
        tint(btnLoserGreen, loserGreen ? "#059669" : "#BFA0F5");
        btnLoserGreen.setTextColor(Color.parseColor(loserGreen ? "#FFFFFF" : "#1F2937"));
        tint(btnLoserYellow, loserYellow ? "#D97706" : "#BFA0F5");
        btnLoserYellow.setTextColor(Color.parseColor(loserYellow ? "#FFFFFF" : "#1F2937"));
        tint(btnLoserBlue, loserBlue ? "#2563EB" : "#BFA0F5");
        btnLoserBlue.setTextColor(Color.parseColor(loserBlue ? "#FFFFFF" : "#1F2937"));

        tvTurn.setText(activeTurn);
        tvTurn.setTextColor(getTurnColorOnYellow(activeTurn));
        tvDice.setText(activeDice >= 1 && activeDice <= 6 ? String.valueOf(activeDice) : "—");

        if (activeFixed != null) {
            tvFixedBadge.setVisibility(View.VISIBLE);
            tvFixedBadge.setText("FIXED: " + activeFixed + " ✕");
        } else {
            tvFixedBadge.setVisibility(View.GONE);
        }

        // Fixed dice buttons 1-6
        for (int i = 0; i < diceButtons.length; i++) {
            boolean selected = activeFixed != null && activeFixed == (i + 1);
            tint(diceButtons[i], selected ? "#A3F77B" : "#2C303C");
            diceButtons[i].setTextColor(Color.parseColor(selected ? "#111318" : "#E5E7EB"));
        }

        if (activeFixed != null) {
            btnRoll.setText("Roll " + activeFixed + " (Locked)");
            tint(btnRoll, "#A3F77B");
        } else {
            btnRoll.setText("Roll Dice");
            tint(btnRoll, "#FBE375");
        }
        btnRoll.setEnabled(controlsLive);
        btnRoll.setAlpha(controlsLive ? 1f : 0.45f);

        tint(btnPause, "#252833");
        tint(btnResume, "#252833");
        tint(btnSkip, "#252833");
        tint(btnReset, "#DC2626");
        for (Button b : new Button[]{btnPause, btnResume, btnSkip, btnReset}) {
            b.setEnabled(controlsLive);
            b.setAlpha(controlsLive ? 1f : 0.45f);
        }

        btnAutoMove.setText(activeAuto ? "Auto-Move: On" : "Auto-Move: Off");
        tint(btnAutoMove, activeAuto ? "#059669" : "#252833");
        btnAutoMove.setTextColor(Color.parseColor("#FFFFFF"));
    }

    private void renderConsoleFromHub() {
        // Console removed in minimal bento UI
    }

    private static void tint(View v, String hexColor) {
        ViewCompat.setBackgroundTintList(v, ColorStateList.valueOf(Color.parseColor(hexColor)));
    }

    private static int getTurnColorOnYellow(String turn) {
        if (turn == null) return Color.parseColor("#111318");
        switch (turn.toUpperCase()) {
            case "RED":
                return Color.parseColor("#B91C1C");
            case "GREEN":
                return Color.parseColor("#047857");
            case "YELLOW":
                return Color.parseColor("#92400E");
            case "BLUE":
                return Color.parseColor("#1D4ED8");
            default:
                return Color.parseColor("#111318");
        }
    }

    private static int getTurnColor(String turn) {
        if (turn == null) return Color.WHITE;
        switch (turn.toUpperCase()) {
            case "RED":
                return Color.parseColor("#EF4444");
            case "GREEN":
                return Color.parseColor("#10B981");
            case "YELLOW":
                return Color.parseColor("#F59E0B");
            case "BLUE":
                return Color.parseColor("#3B82F6");
            default:
                return Color.parseColor("#F8FAFC");
        }
    }

    private static String getTurnHighlightHex(String turn) {
        if (turn == null) return "#2563EB";
        switch (turn.toUpperCase()) {
            case "RED":
                return "#DC2626";
            case "GREEN":
                return "#059669";
            case "YELLOW":
                return "#D97706";
            case "BLUE":
                return "#2563EB";
            default:
                return "#2563EB";
        }
    }
}
