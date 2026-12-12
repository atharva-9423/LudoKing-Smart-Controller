package app.ludo.atharva;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.ludo.atharva.engine.ProvablyFairDiceEngine;

public class ProvablyFairDiceEngineTest {

    @Test
    public void deterministicSeeds_produceIdenticalSequence() {
        ProvablyFairDiceEngine a = new ProvablyFairDiceEngine("server-seed-123", "client-seed-abc");
        ProvablyFairDiceEngine b = new ProvablyFairDiceEngine("server-seed-123", "client-seed-abc");

        for (int i = 0; i < 25; i++) {
            assertEquals(a.rollDie(), b.rollDie());
            assertEquals(a.nextFloat(), b.nextFloat(), 1e-12);
        }
        assertEquals(50L, a.getNonce());
    }

    @Test
    public void rollDie_alwaysInRangeOneToSixWithAllFacesSeen() {
        ProvablyFairDiceEngine engine = new ProvablyFairDiceEngine("test-seed-xyz", "ludo-client");
        boolean[] seen = new boolean[7];
        for (int i = 0; i < 300; i++) {
            int face = engine.rollDie();
            assertTrue(face >= 1 && face <= 6);
            seen[face] = true;
        }
        for (int f = 1; f <= 6; f++) {
            assertTrue("Expected face " + f + " to appear", seen[f]);
        }
    }

    @Test
    public void nextFloat_alwaysInHalfOpenUnitInterval() {
        ProvablyFairDiceEngine engine = new ProvablyFairDiceEngine("float-seed", "client");
        for (int i = 0; i < 200; i++) {
            double v = engine.nextFloat();
            assertTrue(v >= 0.0 && v < 1.0);
        }
    }
}
