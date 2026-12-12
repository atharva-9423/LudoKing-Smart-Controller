package app.ludo.atharva.controller;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-process controller hub uniting the main Ludo game (HomeActivity & MainActivity)
 * with the built-in Remote Control page and optional Wi-Fi external controller server.
 */
public class RemoteControllerHub {

    private static final String PREFS = "ludo_remote_hub_prefs";
    private static final String KEY_AUTO_MOVE = "auto_move_enabled";
    private static final String KEY_BANNER_VISIBLE = "banner_visible";
    private static final int MAX_LOG_LINES = 150;

    public interface GameBridge {
        void onSetFixedDice(Integer fixedValue);
        void onRollDice(Integer fixedValue);
        void onMovePiece(int pieceIndex);
        void onSetAutoMove(boolean enabled);
        void onSetBannerVisible(boolean visible);
        void onPauseGame();
        void onResumeGame();
        void onSkipTurn();
        void onResetBoard();
        default void onSetTargetLoser(String loserColor) {}
    }

    public interface UiListener {
        void onStateChanged(StateSnapshot snapshot);
        void onLogAdded(String line);
        void onWinner(String winnerName, String color);
    }

    public static final class StateSnapshot {
        public final boolean gameActive;
        public final String currentTurn;
        public final int currentDice;
        public final Integer fixedDice;
        public final boolean autoMoveEnabled;
        public final boolean bannerVisible;
        public final boolean paused;
        public final int selectedPieceIndex;
        public final String[] pieceStates;
        public final boolean hostServerRunning;
        public final boolean externalClientConnected;
        public final String hostIp;
        public final int hostPort;
        public final String hostPin;
        public final String targetLoser;

        StateSnapshot(
                boolean gameActive,
                String currentTurn,
                int currentDice,
                Integer fixedDice,
                boolean autoMoveEnabled,
                boolean bannerVisible,
                boolean paused,
                int selectedPieceIndex,
                String[] pieceStates,
                boolean hostServerRunning,
                boolean externalClientConnected,
                String hostIp,
                int hostPort,
                String hostPin,
                String targetLoser) {
            this.gameActive = gameActive;
            this.currentTurn = currentTurn;
            this.currentDice = currentDice;
            this.fixedDice = fixedDice;
            this.autoMoveEnabled = autoMoveEnabled;
            this.bannerVisible = bannerVisible;
            this.paused = paused;
            this.selectedPieceIndex = selectedPieceIndex;
            this.pieceStates = pieceStates;
            this.hostServerRunning = hostServerRunning;
            this.externalClientConnected = externalClientConnected;
            this.hostIp = hostIp;
            this.hostPort = hostPort;
            this.hostPin = hostPin;
            this.targetLoser = targetLoser;
        }
    }

    public interface Dispatcher {
        void dispatch(Runnable r);
    }

    private static RemoteControllerHub instance;

    private final SharedPreferences prefs;
    private final Dispatcher dispatcher;
    private final CopyOnWriteArrayList<UiListener> listeners = new CopyOnWriteArrayList<>();
    private final List<String> logBuffer = new ArrayList<>();

    private Object bridgeOwner = null;
    private GameBridge gameBridge = null;

    private boolean gameActive = false;
    private String currentTurn = "â€”";
    private int currentDice = -1;
    private Integer fixedDice = null;
    private boolean autoMoveEnabled = false;
    private boolean bannerVisible = false;
    private boolean paused = false;
    private int selectedPieceIndex = 0;
    private String[] pieceStates = new String[]{"â€”", "â€”", "â€”", "â€”"};

    private boolean hostServerRunning = false;
    private boolean externalClientConnected = false;
    private String hostIp = "127.0.0.1";
    private int hostPort = 8080;
    private String hostPin = "----";
    private String targetLoser = null;

    public static synchronized RemoteControllerHub getInstance(Context context) {
        if (instance == null) {
            Context appCtx = context.getApplicationContext();
            SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            Handler mainHandler = new Handler(Looper.getMainLooper());
            instance = new RemoteControllerHub(sp, r -> {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    r.run();
                } else {
                    mainHandler.post(r);
                }
            });
        }
        return instance;
    }

    /** Constructor exposed for pure JVM unit tests (no Android runtime required). */
    public RemoteControllerHub() {
        this(null, Runnable::run);
    }

    private RemoteControllerHub(SharedPreferences prefs, Dispatcher dispatcher) {
        this.prefs = prefs;
        this.dispatcher = dispatcher;
        if (prefs != null) {
            this.autoMoveEnabled = prefs.getBoolean(KEY_AUTO_MOVE, false);
            this.bannerVisible = prefs.getBoolean(KEY_BANNER_VISIBLE, false);
        }
        appendLogInternal("[REMOTE] In-app controller ready.");
    }

    public void addListener(UiListener listener) {
        if (listener == null) return;
        listeners.addIfAbsent(listener);
        StateSnapshot snap = getSnapshot();
        dispatcher.dispatch(() -> listener.onStateChanged(snap));
    }

    public void removeListener(UiListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public synchronized void registerGameBridge(Object owner, GameBridge bridge) {
        this.bridgeOwner = owner;
        this.gameBridge = bridge;
        this.gameActive = (bridge != null);
        this.paused = false;
        this.currentDice = -1;
        appendLogInternal("[REMOTE] Live game linked to Remote Page.");
        notifyStateChanged();
    }

    public synchronized void unregisterGameBridge(Object owner) {
        if (this.bridgeOwner != owner) return;
        this.bridgeOwner = null;
        this.gameBridge = null;
        this.gameActive = false;
        this.paused = false;
        this.currentTurn = "â€”";
        this.currentDice = -1;
        this.pieceStates = new String[]{"â€”", "â€”", "â€”", "â€”"};
        notifyStateChanged();
    }

    public synchronized void syncFromGame(
            String turn,
            int dice,
            Integer fixedDice,
            boolean autoMoveEnabled,
            boolean bannerVisible,
            boolean paused,
            String[] pieceStates,
            boolean hostServerRunning,
            boolean externalClientConnected,
            String hostIp,
            int hostPort,
            String hostPin) {
        this.currentTurn = (turn == null || turn.trim().isEmpty()) ? "â€”" : turn.toUpperCase();
        this.currentDice = dice;
        this.fixedDice = (fixedDice != null && fixedDice >= 1 && fixedDice <= 6) ? fixedDice : null;
        this.autoMoveEnabled = autoMoveEnabled;
        this.bannerVisible = bannerVisible;
        this.paused = paused;
        if (pieceStates != null && pieceStates.length == 4) {
            this.pieceStates = Arrays.copyOf(pieceStates, 4);
        }
        this.hostServerRunning = hostServerRunning;
        this.externalClientConnected = externalClientConnected;
        this.hostIp = hostIp == null ? "127.0.0.1" : hostIp;
        this.hostPort = hostPort;
        this.hostPin = hostPin == null ? "----" : hostPin;
        persistPrefs();
        notifyStateChanged();
    }

    public synchronized StateSnapshot getSnapshot() {
        return new StateSnapshot(
                gameActive,
                currentTurn,
                currentDice,
                fixedDice,
                autoMoveEnabled,
                bannerVisible,
                paused,
                selectedPieceIndex,
                Arrays.copyOf(pieceStates, 4),
                hostServerRunning,
                externalClientConnected,
                hostIp,
                hostPort,
                hostPin,
                targetLoser);
    }

    public synchronized List<String> getLogs() {
        return Collections.unmodifiableList(new ArrayList<>(logBuffer));
    }

    public synchronized Integer getFixedDice() {
        return fixedDice;
    }

    public synchronized String getTargetLoser() {
        return targetLoser;
    }

    public void setTargetLoser(String loserColor) {
        String normalized = normalizeColor(loserColor);
        GameBridge bridge;
        synchronized (this) {
            this.targetLoser = normalized;
            bridge = this.gameBridge;
        }
        appendLogInternal(normalized == null
                ? "[REMOTE] Target loser cleared (fair rolls)."
                : "[REMOTE] Target loser set to " + normalized.toUpperCase() + ".");
        if (bridge != null) {
            bridge.onSetTargetLoser(normalized);
        }
        notifyStateChanged();
    }

    private static String normalizeColor(String color) {
        if (color == null) return null;
        String c = color.trim().toLowerCase();
        if (c.equals("red") || c.equals("green") || c.equals("yellow") || c.equals("blue")) {
            return c;
        }
        return null;
    }

    public synchronized boolean isAutoMoveEnabled() {
        return autoMoveEnabled;
    }

    public synchronized boolean isBannerVisible() {
        return bannerVisible;
    }

    public synchronized boolean isGameActive() {
        return gameActive;
    }

    // â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€ Actions triggered by UI â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€

    public void setFixedDice(Integer value) {
        Integer normalized = (value != null && value >= 1 && value <= 6) ? value : null;
        GameBridge bridge;
        synchronized (this) {
            this.fixedDice = normalized;
            bridge = this.gameBridge;
        }
        appendLogInternal(normalized == null
                ? "[REMOTE] Fixed dice cleared (random rolls)."
                : "[REMOTE] Fixed dice locked to " + normalized + ".");
        if (bridge != null) {
            bridge.onSetFixedDice(normalized);
        }
        notifyStateChanged();
    }

    public void toggleFixedDice(int value) {
        Integer next;
        synchronized (this) {
            next = (fixedDice != null && fixedDice == value) ? null : value;
        }
        setFixedDice(next);
    }

    public boolean rollDice() {
        GameBridge bridge;
        Integer value;
        synchronized (this) {
            bridge = this.gameBridge;
            value = this.fixedDice;
        }
        if (bridge == null) {
            appendLogInternal("[REMOTE] Start a match first to roll the dice.");
            return false;
        }
        bridge.onRollDice(value);
        appendLogInternal(value != null
                ? "[REMOTE] Rolling fixed dice (" + value + ")â€¦"
                : "[REMOTE] Rolling diceâ€¦");
        return true;
    }

    public void selectPiece(int index) {
        if (index < 0 || index > 3) return;
        synchronized (this) {
            this.selectedPieceIndex = index;
        }
        notifyStateChanged();
    }

    public boolean moveSelectedPiece() {
        GameBridge bridge;
        int idx;
        boolean auto;
        synchronized (this) {
            bridge = this.gameBridge;
            idx = this.selectedPieceIndex;
            auto = this.autoMoveEnabled;
        }
        if (bridge == null) {
            appendLogInternal("[REMOTE] Start a match first to move a piece.");
            return false;
        }
        if (auto) {
            appendLogInternal("[REMOTE] AUTO-MOVE is ON â€” pieces move automatically.");
            return false;
        }
        bridge.onMovePiece(idx);
        return true;
    }

    public void toggleAutoMove() {
        setAutoMoveEnabled(!isAutoMoveEnabled());
    }

    public void setAutoMoveEnabled(boolean enabled) {
        GameBridge bridge;
        synchronized (this) {
            this.autoMoveEnabled = enabled;
            bridge = this.gameBridge;
            persistPrefs();
        }
        appendLogInternal("[REMOTE] Auto-Move " + (enabled ? "ON" : "OFF"));
        if (bridge != null) {
            bridge.onSetAutoMove(enabled);
        }
        notifyStateChanged();
    }

    public void toggleBannerVisible() {
        setBannerVisible(!isBannerVisible());
    }

    public void setBannerVisible(boolean visible) {
        GameBridge bridge;
        synchronized (this) {
            this.bannerVisible = visible;
            bridge = this.gameBridge;
            persistPrefs();
        }
        appendLogInternal("[REMOTE] Game Status Banner " + (visible ? "SHOWN" : "HIDDEN"));
        if (bridge != null) {
            bridge.onSetBannerVisible(visible);
        }
        notifyStateChanged();
    }

    public boolean pauseGame() {
        GameBridge bridge;
        synchronized (this) {
            bridge = this.gameBridge;
            if (bridge != null) this.paused = true;
        }
        if (bridge == null) {
            appendLogInternal("[REMOTE] No active match to pause.");
            return false;
        }
        bridge.onPauseGame();
        appendLogInternal("[REMOTE] Game paused.");
        notifyStateChanged();
        return true;
    }

    public boolean resumeGame() {
        GameBridge bridge;
        synchronized (this) {
            bridge = this.gameBridge;
            if (bridge != null) this.paused = false;
        }
        if (bridge == null) {
            appendLogInternal("[REMOTE] No active match to resume.");
            return false;
        }
        bridge.onResumeGame();
        appendLogInternal("[REMOTE] Game resumed.");
        notifyStateChanged();
        return true;
    }

    public boolean skipTurn() {
        GameBridge bridge;
        synchronized (this) {
            bridge = this.gameBridge;
        }
        if (bridge == null) {
            appendLogInternal("[REMOTE] No active match to skip turn.");
            return false;
        }
        bridge.onSkipTurn();
        appendLogInternal("[REMOTE] Skipped turn.");
        return true;
    }

    public boolean resetBoard() {
        GameBridge bridge;
        synchronized (this) {
            bridge = this.gameBridge;
        }
        if (bridge == null) {
            appendLogInternal("[REMOTE] No active match to reset.");
            return false;
        }
        bridge.onResetBoard();
        appendLogInternal("[REMOTE] Board reset requested.");
        return true;
    }

    public void addLog(String line) {
        if (line == null || line.trim().isEmpty()) return;
        appendLogInternal(line);
    }

    public void notifyWinner(String winnerName, String color) {
        String label = (winnerName == null || winnerName.trim().isEmpty())
                ? (color == null ? "A player" : color.toUpperCase())
                : winnerName;
        appendLogInternal("[GAME] ðŸ† " + label + " won!");
        for (UiListener listener : listeners) {
            dispatcher.dispatch(() -> listener.onWinner(label, color));
        }
    }

    private void appendLogInternal(String line) {
        synchronized (this) {
            logBuffer.add(line);
            while (logBuffer.size() > MAX_LOG_LINES) {
                logBuffer.remove(0);
            }
        }
        for (UiListener listener : listeners) {
            dispatcher.dispatch(() -> listener.onLogAdded(line));
        }
    }

    private void notifyStateChanged() {
        StateSnapshot snap = getSnapshot();
        for (UiListener listener : listeners) {
            dispatcher.dispatch(() -> listener.onStateChanged(snap));
        }
    }

    private void persistPrefs() {
        if (prefs == null) return;
        prefs.edit()
                .putBoolean(KEY_AUTO_MOVE, autoMoveEnabled)
                .putBoolean(KEY_BANNER_VISIBLE, bannerVisible)
                .apply();
    }
}
