package app.ludo.atharva;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.ludo.atharva.engine.BoardCollisionRules;
import app.ludo.atharva.engine.BoardCollisionRules.TokenInfo;

public class BoardCollisionRulesTest {

    private static Set<Integer> defaultSafeSpots() {
        return new HashSet<>(Arrays.asList(0, 8, 13, 21, 26, 34, 39, 47));
    }

    @Test
    public void singleEnemyToken_onNormalSquare_isCaptured() {
        List<TokenInfo> board = Arrays.asList(
                new TokenInfo("red", true, false, false, 10, "r1"),
                new TokenInfo("blue", true, false, false, 10, "b1")
        );
        Set<Integer> safe = defaultSafeSpots();

        assertTrue(BoardCollisionRules.canLandOnSquare("red", 10, board, safe, false));
        List<TokenInfo> captured = BoardCollisionRules.findCapturableTokens("red", 10, board, safe, false);
        assertEquals(1, captured.size());
        assertEquals("b1", captured.get(0).tag);
    }

    @Test
    public void sameColorBlockade_onNormalSquare_blocksMoveAndCannotBeCaptured() {
        List<TokenInfo> board = Arrays.asList(
                new TokenInfo("blue", true, false, false, 15, "b1"),
                new TokenInfo("blue", true, false, false, 15, "b2")
        );
        Set<Integer> safe = defaultSafeSpots();

        assertTrue(BoardCollisionRules.hasOpponentBlockade("red", 15, board, safe, false));
        assertFalse(BoardCollisionRules.canLandOnSquare("red", 15, board, safe, false));
        List<TokenInfo> captured = BoardCollisionRules.findCapturableTokens("red", 15, board, safe, false);
        assertTrue(captured.isEmpty());
    }

    @Test
    public void breakingBlockade_leavesRemainingTokenVulnerableToNextOpponentCapture() {
        // Initially blue has a blockade on square 15
        TokenInfo b1 = new TokenInfo("blue", true, false, false, 15, "b1");
        TokenInfo b2 = new TokenInfo("blue", true, false, false, 15, "b2");
        Set<Integer> safe = defaultSafeSpots();

        assertFalse(BoardCollisionRules.canLandOnSquare("red", 15, Arrays.asList(b1, b2), safe, false));

        // Blue moves b2 away to square 19 -> b1 remains alone on 15, not auto-captured
        TokenInfo b2Moved = new TokenInfo("blue", true, false, false, 19, "b2");
        List<TokenInfo> afterBreak = Arrays.asList(b1, b2Moved);
        assertFalse(BoardCollisionRules.hasOpponentBlockade("red", 15, afterBreak, safe, false));
        assertTrue(BoardCollisionRules.canLandOnSquare("red", 15, afterBreak, safe, false));

        // Now red lands on 15 and captures b1
        List<TokenInfo> captured = BoardCollisionRules.findCapturableTokens("red", 15, afterBreak, safe, false);
        assertEquals(1, captured.size());
        assertEquals("b1", captured.get(0).tag);
    }

    @Test
    public void safeSquare_allowsCoexistenceAndPreventsCaptureAndBlockade() {
        List<TokenInfo> board = Arrays.asList(
                new TokenInfo("blue", true, false, false, 8, "b1"),
                new TokenInfo("blue", true, false, false, 8, "b2"),
                new TokenInfo("green", true, false, false, 8, "g1")
        );
        Set<Integer> safe = defaultSafeSpots();

        assertFalse(BoardCollisionRules.hasOpponentBlockade("red", 8, board, safe, false));
        assertTrue(BoardCollisionRules.canLandOnSquare("red", 8, board, safe, false));
        assertTrue(BoardCollisionRules.findCapturableTokens("red", 8, board, safe, false).isEmpty());
    }

    @Test
    public void inactiveAndCompletedTokens_neverCaptureOrFormBlockade() {
        List<TokenInfo> board = Arrays.asList(
                new TokenInfo("blue", false, false, false, 18, "bInactive"),
                new TokenInfo("blue", true, true, false, 18, "bCompleted"),
                new TokenInfo("blue", true, false, true, 18, "bWinnerZone")
        );
        Set<Integer> safe = defaultSafeSpots();

        assertFalse(BoardCollisionRules.hasOpponentBlockade("red", 18, board, safe, false));
        assertTrue(BoardCollisionRules.canLandOnSquare("red", 18, board, safe, false));
        assertTrue(BoardCollisionRules.findCapturableTokens("red", 18, board, safe, false).isEmpty());
    }

    @Test
    public void completeCollisionDetection_capturesAllSingletonsOnSquare() {
        List<TokenInfo> board = new ArrayList<>();
        board.add(new TokenInfo("blue", true, false, false, 20, "b1"));
        board.add(new TokenInfo("green", true, false, false, 20, "g1"));
        Set<Integer> safe = defaultSafeSpots();

        List<TokenInfo> captured = BoardCollisionRules.findCapturableTokens("red", 20, board, safe, false);
        assertEquals(2, captured.size());
    }
}
