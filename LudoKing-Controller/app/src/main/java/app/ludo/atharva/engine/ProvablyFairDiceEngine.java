package app.ludo.atharva.engine;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Provably Fair RNG Dice Engine ported from dinethlive/provably-fair-rng:
 * - HMAC-SHA256 byte stream over "{clientSeed}:{nonce}:{cursor}" keyed by serverSeed
 * - 4-byte big-endian uint32 segments with unbiased rejection sampling (uniformInt)
 * - Horner-sum [0, 1) float sampling (nextFloat) for weighted suspense/endgame rolls
 */
public class ProvablyFairDiceEngine {

    private static final int SEGMENT_SIZE = 4;
    private static final long MAX_UINT32 = 0x1_0000_0000L;

    private final byte[] serverSeedBytes;
    private final String clientSeed;
    private long nonce = 0L;

    public ProvablyFairDiceEngine() {
        this(generateRandomHex(32), "ludo-match-" + generateRandomHex(8));
    }

    public ProvablyFairDiceEngine(String serverSeed, String clientSeed) {
        if (serverSeed == null || serverSeed.isEmpty()) {
            throw new IllegalArgumentException("serverSeed must not be empty");
        }
        this.serverSeedBytes = serverSeed.getBytes(StandardCharsets.UTF_8);
        this.clientSeed = (clientSeed == null) ? "" : clientSeed;
    }

    private static String generateRandomHex(int numBytes) {
        byte[] bytes = new byte[numBytes];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(numBytes * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public synchronized long getNonce() {
        return nonce;
    }

    /**
     * Rolls a fair 6-sided die in [1, 6] using HMAC-SHA256 + uint32 rejection sampling.
     */
    public synchronized int rollDie() {
        return nextUniformInt(6) + 1;
    }

    /**
     * Draws an unbiased uniform integer in [0, range) using uint32 rejection sampling,
     * advancing the nonce for each roll.
     */
    public synchronized int nextUniformInt(int range) {
        if (range < 1) {
            throw new IllegalArgumentException("range must be >= 1, got " + range);
        }
        if (range == 1) {
            nonce++;
            return 0;
        }
        HmacByteStream stream = new HmacByteStream(serverSeedBytes, clientSeed, nonce++);
        long maxValid = (MAX_UINT32 / range) * range;
        while (true) {
            long drawn = stream.nextUint32();
            if (drawn < maxValid) {
                return (int) (drawn % range);
            }
        }
    }

    /**
     * Draws a [0.0, 1.0) double using the Stake-compatible Horner sum from the HMAC-SHA256 stream.
     */
    public synchronized double nextFloat() {
        HmacByteStream stream = new HmacByteStream(serverSeedBytes, clientSeed, nonce++);
        return stream.nextFloat();
    }

    /**
     * Deterministic HMAC-SHA256 byte stream matching packages/rng-core/src/hmac.ts.
     */
    public static final class HmacByteStream {
        private final byte[] serverSeedKey;
        private final String clientSeed;
        private final long nonce;

        private long cursor = 0L;
        private byte[] buffer;
        private int offset = 0;

        public HmacByteStream(byte[] serverSeedKey, String clientSeed, long nonce) {
            this.serverSeedKey = serverSeedKey;
            this.clientSeed = clientSeed;
            this.nonce = nonce;
            this.buffer = computeHash(0L);
        }

        private byte[] computeHash(long cur) {
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(serverSeedKey, "HmacSHA256"));
                String msg = clientSeed + ":" + nonce + ":" + cur;
                return mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("HmacSHA256 unavailable", e);
            }
        }

        private void ensureSegment() {
            if (offset + SEGMENT_SIZE > buffer.length) {
                cursor += 1L;
                buffer = computeHash(cursor);
                offset = 0;
            }
        }

        public long nextUint32() {
            ensureSegment();
            long b0 = buffer[offset] & 0xFFL;
            long b1 = buffer[offset + 1] & 0xFFL;
            long b2 = buffer[offset + 2] & 0xFFL;
            long b3 = buffer[offset + 3] & 0xFFL;
            offset += SEGMENT_SIZE;
            return (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
        }

        public double nextFloat() {
            ensureSegment();
            double value = 0.0;
            double denom = 256.0;
            for (int i = 0; i < SEGMENT_SIZE; i++) {
                int b = buffer[offset + i] & 0xFF;
                value += b / denom;
                denom *= 256.0;
            }
            offset += SEGMENT_SIZE;
            return value;
        }
    }
}
