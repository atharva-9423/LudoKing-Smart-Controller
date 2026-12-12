package app.ludo.atharva.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, testable Ludo board collision and same-color blockade rules.
 *
 * Rules enforced:
 * - Only active tokens currently on the main track (0..51, not in home or winner stretch) participate.
 * - Safe squares allow multiple colors to coexist without capture or blockade.
 * - 2+ active same-color tokens on a normal square form a blockade that opponents cannot land on or capture.
 * - Breaking a blockade leaves the remaining token vulnerable to normal capture on future opponent moves.
 * - Landing on a normal square with a single enemy token captures it (and checks all tokens on that square).
 */
public final class BoardCollisionRules {

    private BoardCollisionRules() {}

    public static final class TokenInfo {
        public final String color;
        public final boolean isAlive;
        public final boolean completed;
        public final boolean inWinnerZone;
        public final int currBlock;
        public final Object tag;

        public TokenInfo(
                String color,
                boolean isAlive,
                boolean completed,
                boolean inWinnerZone,
                int currBlock,
                Object tag) {
            this.color = color;
            this.isAlive = isAlive;
            this.completed = completed;
            this.inWinnerZone = inWinnerZone;
            this.currBlock = currBlock;
            this.tag = tag;
        }
    }

    public static boolean isEligibleOnBoard(TokenInfo token) {
        return token != null
                && token.color != null
                && token.isAlive
                && !token.completed
                && !token.inWinnerZone
                && token.currBlock >= 0
                && token.currBlock <= 51;
    }

    public static boolean areTeammates(String c1, String c2, boolean isTeamUp) {
        if (!isTeamUp || c1 == null || c2 == null) return false;
        String a = c1.toLowerCase();
        String b = c2.toLowerCase();
        return (a.equals("red") && b.equals("yellow"))
                || (a.equals("yellow") && b.equals("red"))
                || (a.equals("blue") && b.equals("green"))
                || (a.equals("green") && b.equals("blue"));
    }

    /**
     * Returns true if any opponent color has 2 or more active tokens forming a blockade at targetBox.
     * Safe squares and home-stretch squares (< 0 or > 51) never form blockades.
     */
    public static boolean hasOpponentBlockade(
            String moverColor,
            int targetBox,
            Collection<TokenInfo> allTokens,
            Set<Integer> safeSpots,
            boolean isTeamUp) {
        if (moverColor == null || allTokens == null) return false;
        if (targetBox < 0 || targetBox > 51) return false;
        if (safeSpots != null && safeSpots.contains(targetBox)) return false;

        Map<String, Integer> countsByColor = new HashMap<>();
        for (TokenInfo t : allTokens) {
            if (!isEligibleOnBoard(t) || t.currBlock != targetBox) continue;
            if (t.color.equalsIgnoreCase(moverColor) || areTeammates(moverColor, t.color, isTeamUp)) {
                continue;
            }
            String key = t.color.toLowerCase();
            int next = (countsByColor.containsKey(key) ? countsByColor.get(key) : 0) + 1;
            if (next >= 2) {
                return true;
            }
            countsByColor.put(key, next);
        }
        return false;
    }

    /**
     * Returns true if a token of moverColor is legally allowed to land on targetBox.
     * Landing on an opponent blockade on a normal square is invalid.
     */
    public static boolean canLandOnSquare(
            String moverColor,
            int targetBox,
            Collection<TokenInfo> allTokens,
            Set<Integer> safeSpots,
            boolean isTeamUp) {
        return !hasOpponentBlockade(moverColor, targetBox, allTokens, safeSpots, isTeamUp);
    }

    /**
     * Finds all enemy tokens that must be captured when killerColor lands on targetBox.
     * Checks every token on the board rather than stopping at the first match.
     */
    public static List<TokenInfo> findCapturableTokens(
            String killerColor,
            int targetBox,
            Collection<TokenInfo> allTokens,
            Set<Integer> safeSpots,
            boolean isTeamUp) {
        List<TokenInfo> captured = new ArrayList<>();
        if (killerColor == null || allTokens == null) return captured;
        if (targetBox < 0 || targetBox > 51) return captured;
        if (safeSpots != null && safeSpots.contains(targetBox)) return captured;
        if (hasOpponentBlockade(killerColor, targetBox, allTokens, safeSpots, isTeamUp)) {
            return captured;
        }

        for (TokenInfo t : allTokens) {
            if (!isEligibleOnBoard(t) || t.currBlock != targetBox) continue;
            if (t.color.equalsIgnoreCase(killerColor) || areTeammates(killerColor, t.color, isTeamUp)) {
                continue;
            }
            captured.add(t);
        }
        return captured;
    }
}
