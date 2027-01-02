package il.ac.bgu.cs.bp.bpjs.bprogramio;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.io.StreamCorruptedException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class StreamDeltaTest {

    private static byte[] serialize(Object o) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(o);
        }
        return bytes.toByteArray();
    }

    /** Lists that refer to each other, so the stream has many references. */
    private static List<Object> linkedLists(int count) {
        List<Object> all = new ArrayList<>();
        List<Object> previous = all;
        for (int i = 0; i < count; i++) {
            List<Object> current = new ArrayList<>(Arrays.asList("item" + i, previous, all));
            all.add(current);
            previous = current;
        }
        return all;
    }

    private static byte[] assertRoundTrip(byte[] base, byte[] target) throws Exception {
        StreamDelta sut = new StreamDelta(base);
        byte[] delta = sut.encode(target);
        assertArrayEquals(target, sut.decode(delta, 0, target.length));
        return delta;
    }

    @Test
    public void shiftedReferencesAreCheap() throws Exception {
        List<Object> lists = linkedLists(2000);
        byte[] base = serialize(lists);
        lists.add(0, "new at the start");
        lists.add(1000, "new in the middle");
        ((List<Object>) lists.get(1500)).add("new inside an item");

        byte[] delta = assertRoundTrip(base, serialize(lists));
        assertTrue("Delta should be small, was " + delta.length + " of " + base.length, delta.length < 500);
    }

    @Test
    public void manyReferencesRoundTrip() throws Exception {
        // more than 65536 references, so that numbers need a third byte
        List<Object> lists = linkedLists(40_000);
        byte[] base = serialize(lists);
        lists.add(0, "new");
        byte[] delta = assertRoundTrip(base, serialize(lists));
        assertTrue("Delta should be small, was " + delta.length + " of " + base.length, delta.length < base.length / 100);
    }

    @Test
    public void anyBytesRoundTrip() throws Exception {
        Random rnd = new Random(26);
        byte[] reference = {0x71, 0, 0x7E};
        for (int round = 0; round < 300; round++) {
            byte[] base = new byte[rnd.nextInt(2000)];
            rnd.nextBytes(base);
            // things that look like references, also overlapping and at the end
            for (int i = 0; i + 3 <= base.length; i += 1 + rnd.nextInt(9)) {
                System.arraycopy(reference, 0, base, i, 3);
            }
            byte[] target = Arrays.copyOf(base, rnd.nextInt(2000));
            for (int i = rnd.nextInt(5); i > 0 && target.length > 0; i--) {
                target[rnd.nextInt(target.length)]++;
            }
            assertRoundTrip(base, target);
            assertRoundTrip(target, base);
        }
        assertRoundTrip(new byte[0], new byte[0]);
    }

    @Test
    public void damagedDeltaIsRejected() throws Exception {
        List<Object> lists = linkedLists(100);
        StreamDelta sut = new StreamDelta(serialize(lists));
        lists.add(0, "new");
        byte[] target = serialize(lists);
        byte[] delta = sut.encode(target);

        for (int length = 0; length < delta.length; length++) {
            byte[] damaged = Arrays.copyOf(delta, length);
            try {
                byte[] decoded = sut.decode(damaged, 0, target.length);
                fail("Accepted a delta cut to " + damaged.length + ", equal: " + Arrays.equals(decoded, target));
            } catch (StreamCorruptedException expected) {
                // this is what we want
            }
        }
    }
}