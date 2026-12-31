package il.ac.bgu.cs.bp.bpjs.bprogramio;

import java.io.StreamCorruptedException;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ByteDeltaTest {

    private static byte[] random(Random rnd, int length) {
        byte[] out = new byte[length];
        rnd.nextBytes(out);
        return out;
    }

    private static byte[] concat(byte[]... parts) {
        int length = Arrays.stream(parts).mapToInt(p -> p.length).sum();
        byte[] out = new byte[length];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    private static byte[] assertRoundTrip(byte[] base, byte[] target) throws Exception {
        ByteDelta sut = new ByteDelta(base);
        byte[] delta = sut.encode(target);
        assertArrayEquals(target, sut.decode(delta, 0, target.length));
        return delta;
    }

    @Test
    public void roundTripsEdgeCases() throws Exception {
        Random rnd = new Random(1);
        byte[] empty = new byte[0];
        byte[] tiny = random(rnd, 15);
        byte[] big = random(rnd, 5000);

        assertRoundTrip(empty, empty);
        assertRoundTrip(empty, big);
        assertRoundTrip(big, empty);
        assertRoundTrip(tiny, tiny);
        assertRoundTrip(tiny, big);
        assertRoundTrip(big, tiny);
        assertRoundTrip(big, big);
        assertRoundTrip(big, random(rnd, 5000));
        assertRoundTrip(new byte[5000], new byte[7001]);
        assertRoundTrip(new byte[5000], big);
    }

    @Test
    public void roundTripsRandomEdits() throws Exception {
        Random rnd = new Random(248);
        for (int round = 0; round < 300; round++) {
            byte[] base = random(rnd, rnd.nextInt(3000));
            if (round % 3 == 0) {
                // few distinct values, so that blocks repeat
                for (int i = 0; i < base.length; i++) base[i] &= 1;
            }
            byte[] target = base;
            int edits = rnd.nextInt(8);
            for (int e = 0; e < edits; e++) {
                int from = rnd.nextInt(target.length + 1);
                int to = Math.min(target.length, from + rnd.nextInt(60));
                target = concat(Arrays.copyOf(target, from),
                                random(rnd, rnd.nextInt(60)),
                                Arrays.copyOfRange(target, to, target.length));
            }
            assertRoundTrip(base, target);
        }
    }

    @Test
    public void movedContentIsCopied() throws Exception {
        Random rnd = new Random(2);
        byte[] base = random(rnd, 50_000);
        byte[] delta = assertRoundTrip(base, concat(random(rnd, 7), base));
        assertTrue("Delta should be small, was " + delta.length, delta.length < 100);
    }

    @Test
    public void damagedDeltaIsRejected() throws Exception {
        Random rnd = new Random(3);
        byte[] base = random(rnd, 1000);
        byte[] target = concat(random(rnd, 30), base, random(rnd, 30));
        ByteDelta sut = new ByteDelta(base);
        byte[] delta = sut.encode(target);

        for (int length = 0; length < delta.length; length++) {
            assertRejected(sut, Arrays.copyOf(delta, length), target.length);
        }
        assertRejected(sut, delta, target.length - 1);
        assertRejected(sut, delta, target.length + 1);
        assertRejected(sut, concat(delta, new byte[]{0}), target.length);
        // no insert, then copy 20 bytes from position 990 of a 1000-byte base
        assertRejected(sut, new byte[]{0, (byte) (990 & 127 | 128), (byte) (990 >>> 7), 20, 0}, 20);
        // a number that does not fit in an int
        assertRejected(sut, new byte[]{-1, -1, -1, -1, -1, -1, 1}, 20);
    }

    private static void assertRejected(ByteDelta sut, byte[] delta, int length) {
        try {
            sut.decode(delta, 0, length);
            fail("Damaged delta was accepted");
        } catch (StreamCorruptedException expected) {
            // this is what we want
        }
    }
}
