package app.ludo.atharva;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import app.ludo.atharva.controller.RemoteControllerHub;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Unit tests for the unified single-app RemoteControllerHub linking
 * the floating button / remote page with MainActivity.
 */
public class RemoteControllerHubTest {

    private static final class RecordingBridge implements RemoteControllerHub.GameBridge {
        Integer lastFixed = -99;
        final List<Integer> rolls = new ArrayList<>();
        final List<Integer> moves = new ArrayList<>();
        Boolean lastAutoMove;
        Boolean lastBannerVisible;
        String lastTargetLoser = "UNSET";
        int loserUpdates = 0;
        int pauses = 0;
        int resumes = 0;
        int skips = 0;
        int resets = 0;

        @Override
        public void onSetFixedDice(Integer fixedValue) {
            lastFixed = fixedValue;
        }

        @Override
        public void onRollDice(Integer fixedValue) {
            rolls.add(fixedValue);
        }

        @Override
        public void onMovePiece(int pieceIndex) {
            moves.add(pieceIndex);
        }

        @Override
        public void onSetAutoMove(boolean enabled) {
            lastAutoMove = enabled;
        }

        @Override
        public void onSetBannerVisible(boolean visible) {
            lastBannerVisible = visible;
        }

        @Override
        public void onPauseGame() {
            pauses++;
        }

        @Override
        public void onResumeGame() {
            resumes++;
        }

        @Override
        public void onSkipTurn() {
            skips++;
        }

        @Override
        public void onResetBoard() {
            resets++;
        }

        @Override
        public void onSetTargetLoser(String loserColor) {
            lastTargetLoser = loserColor;
            loserUpdates++;
        }
    }

    @Test
    public void defaults_bannerHiddenAndLobbyInactive() {
        RemoteControllerHub hub = new RemoteControllerHub();
        RemoteControllerHub.StateSnapshot s = hub.getSnapshot();
        assertFalse(s.gameActive);
        assertFalse(s.bannerVisible);
        assertFalse(s.autoMoveEnabled);
        assertNull(s.fixedDice);
        assertEquals(0, s.selectedPieceIndex);
    }

    @Test
    public void fixedDice_toggleSetsAndClearsStickyValue() {
        RemoteControllerHub hub = new RemoteControllerHub();
        RecordingBridge bridge = new RecordingBridge();
        hub.registerGameBridge("main1", bridge);

        hub.toggleFixedDice(6);
        assertEquals(Integer.valueOf(6), hub.getFixedDice());
        assertEquals(Integer.valueOf(6), bridge.lastFixed);

        // Tapping same number unlocks back to random rolls
        hub.toggleFixedDice(6);
        assertNull(hub.getFixedDice());
        assertNull(bridge.lastFixed);

        // Out-of-range normalizes to null
        hub.setFixedDice(9);
        assertNull(hub.getFixedDice());
    }

    @Test
    public void controls_dispatchedToRegisteredBridge() {
        RemoteControllerHub hub = new RemoteControllerHub();
        assertFalse("Should not roll when lobby only", hub.rollDice());

        RecordingBridge bridge = new RecordingBridge();
        hub.registerGameBridge("match1", bridge);
        hub.setFixedDice(4);
        assertTrue(hub.rollDice());
        assertEquals(1, bridge.rolls.size());
        assertEquals(Integer.valueOf(4), bridge.rolls.get(0));

        hub.selectPiece(2);
        assertTrue(hub.moveSelectedPiece());
        assertEquals(1, bridge.moves.size());
        assertEquals(Integer.valueOf(2), bridge.moves.get(0));

        hub.setAutoMoveEnabled(true);
        assertEquals(Boolean.TRUE, bridge.lastAutoMove);
        assertFalse("Manual move blocked while auto-move is enabled", hub.moveSelectedPiece());

        hub.setBannerVisible(true);
        assertEquals(Boolean.TRUE, bridge.lastBannerVisible);

        assertTrue(hub.pauseGame());
        assertTrue(hub.getSnapshot().paused);
        assertTrue(hub.resumeGame());
        assertFalse(hub.getSnapshot().paused);
        assertTrue(hub.skipTurn());
        assertTrue(hub.resetBoard());
        assertEquals(1, bridge.pauses);
        assertEquals(1, bridge.resumes);
        assertEquals(1, bridge.skips);
        assertEquals(1, bridge.resets);
    }

    @Test
    public void staleOwnerUnregister_doesNotDropNewActivityBridge() {
        RemoteControllerHub hub = new RemoteControllerHub();
        RecordingBridge oldBridge = new RecordingBridge();
        RecordingBridge newBridge = new RecordingBridge();

        hub.registerGameBridge("oldActivity", oldBridge);
        hub.registerGameBridge("newActivity", newBridge);

        // Old activity delayed onDestroy must not unregister new activity
        hub.unregisterGameBridge("oldActivity");
        assertTrue(hub.isGameActive());
        assertTrue(hub.rollDice());
        assertEquals(1, newBridge.rolls.size());
        assertEquals(0, oldBridge.rolls.size());

        hub.unregisterGameBridge("newActivity");
        assertFalse(hub.isGameActive());
    }

    @Test
    public void listenerReceivesStateSyncAndWinnerNotifications() {
        RemoteControllerHub hub = new RemoteControllerHub();
        AtomicReference<RemoteControllerHub.StateSnapshot> latest = new AtomicReference<>();
        AtomicReference<String> winnerRef = new AtomicReference<>();
        AtomicInteger logCount = new AtomicInteger();

        RemoteControllerHub.UiListener listener = new RemoteControllerHub.UiListener() {
            @Override
            public void onStateChanged(RemoteControllerHub.StateSnapshot snapshot) {
                latest.set(snapshot);
            }

            @Override
            public void onLogAdded(String line) {
                logCount.incrementAndGet();
            }

            @Override
            public void onWinner(String winnerName, String color) {
                winnerRef.set(winnerName + ":" + color);
            }
        };

        hub.addListener(listener);
        hub.syncFromGame(
                "green",
                5,
                6,
                true,
                true,
                false,
                new String[]{"Home", "Step 12", "Done", "Home"},
                true,
                false,
                "192.168.1.42",
                8080,
                "4321");

        RemoteControllerHub.StateSnapshot snap = latest.get();
        assertEquals("GREEN", snap.currentTurn);
        assertEquals(5, snap.currentDice);
        assertEquals(Integer.valueOf(6), snap.fixedDice);
        assertTrue(snap.autoMoveEnabled);
        assertTrue(snap.bannerVisible);
        assertArrayEquals(new String[]{"Home", "Step 12", "Done", "Home"}, snap.pieceStates);
        assertEquals("192.168.1.42", snap.hostIp);
        assertEquals("4321", snap.hostPin);

        hub.notifyWinner("Diwas", "GREEN");
        assertEquals("Diwas:GREEN", winnerRef.get());
        assertTrue(logCount.get() >= 1);
    }

    @Test
    public void targetLoser_normalizesValidColorsAndRejectsInvalid() {
        RemoteControllerHub hub = new RemoteControllerHub();
        RecordingBridge bridge = new RecordingBridge();
        hub.registerGameBridge("main1", bridge);

        assertNull(hub.getTargetLoser());

        hub.setTargetLoser("RED");
        assertEquals("red", hub.getTargetLoser());
        assertEquals("red", hub.getSnapshot().targetLoser);
        assertEquals("red", bridge.lastTargetLoser);
        assertEquals(1, bridge.loserUpdates);

        hub.setTargetLoser("purple");
        assertNull(hub.getTargetLoser());
        assertNull(hub.getSnapshot().targetLoser);
        assertNull(bridge.lastTargetLoser);

        hub.setTargetLoser("Blue");
        assertEquals("blue", hub.getTargetLoser());
        assertEquals("blue", bridge.lastTargetLoser);

        hub.setTargetLoser(null);
        assertNull(hub.getTargetLoser());
        assertNull(hub.getSnapshot().targetLoser);
        assertNull(bridge.lastTargetLoser);
    }
}
