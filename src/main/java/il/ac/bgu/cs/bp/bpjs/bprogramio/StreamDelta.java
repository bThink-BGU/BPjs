package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.bprogramio.ByteDelta.Reader;
import java.io.ByteArrayOutputStream;
import java.io.StreamCorruptedException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A {@link ByteDelta} for Java serialization streams. Objects in a stream refer
 * to earlier ones by number, so a single new object changes most references after
 * it. Here, references are encoded separately, as differences from a prediction
 * based on the ones already seen. Works for any bytes. Immutable and thread-safe.
 *
 * <p>For example, adding one object may increase all later references by 1. The
 * first one is saved as a wrong prediction, and the rest are then predicted correctly.
 *
 * <p>Format: length of the reference part, the reference part, and a
 * {@link ByteDelta} of the stream with its reference numbers zeroed. The
 * reference part is repeated [correct prediction count, zigzag error].
 */
final class StreamDelta {

    /** Marker, 4-byte number. Numbers start at 0x7E0000. */
    private static final int REFERENCE_LENGTH = 5;

    private final byte[] base;
    private final ByteDelta contentDelta;

    StreamDelta(byte[] aBase) {
        base = aBase;
        contentDelta = new ByteDelta(withoutReferences(base));
    }

    /** Returns {@code target} as its difference from the base, in the format above. */
    byte[] encode(byte[] target) {
        byte[] content = withoutReferences(target);
        List<int[]> copies = new ArrayList<>();
        byte[] encodedContent = contentDelta.encode(content, copies);

        ByteArrayOutputStream references = new ByteArrayOutputStream();
        Predictor predictor = new Predictor(copies);
        int correct = 0;
        for (int pos = nextReference(target, 0); pos >= 0; pos = nextReference(target, pos + REFERENCE_LENGTH)) {
            int actual = number(target, pos);
            int error = (short) (actual - predictor.predict(pos));
            predictor.learn(actual);
            if (error == 0) {
                correct++;
            } else {
                ByteDelta.writeNumber(references, correct);
                ByteDelta.writeNumber(references, error << 1 ^ error >> 31);
                correct = 0;
            }
        }

        ByteBuffer out = ByteBuffer.allocate(4 + references.size() + encodedContent.length);
        out.putInt(references.size()).put(references.toByteArray()).put(encodedContent);
        return out.array();
    }

    /** Reverses {@link #encode(byte[])}, reading {@code delta} from {@code offset} to its end. */
    byte[] decode(byte[] delta, int offset, int targetLength) throws StreamCorruptedException {
        ByteDelta.checkValid(delta.length - offset >= 4);
        int referencesLength = ByteBuffer.wrap(delta).getInt(offset);
        int start = offset + 4;
        ByteDelta.checkValid(referencesLength >= 0 && referencesLength <= delta.length - start);
        int end = start + referencesLength;

        List<int[]> copies = new ArrayList<>();
        byte[] out = contentDelta.decode(delta, end, targetLength, copies);

        Reader references = new Reader(delta, start);
        Predictor predictor = new Predictor(copies);
        int correct = references.pos < end ? references.readNumber() : Integer.MAX_VALUE;
        for (int pos = nextReference(out, 0); pos >= 0; pos = nextReference(out, pos + REFERENCE_LENGTH)) {
            int actual = predictor.predict(pos);
            if (correct > 0) {
                correct--;
            } else {
                int zigzag = references.readNumber();
                actual += zigzag >>> 1 ^ -(zigzag & 1);
                correct = references.pos < end ? references.readNumber() : Integer.MAX_VALUE;
            }
            out[pos + 3] = (byte) (actual >> 8);
            out[pos + 4] = (byte) actual;
            predictor.learn(number(out, pos));
        }
        ByteDelta.checkValid(references.pos == end);
        return out;
    }

    /** Returns a copy with zeroed reference numbers, so that the same content has the same bytes. */
    private static byte[] withoutReferences(byte[] stream) {
        byte[] out = stream.clone();
        for (int pos = nextReference(out, 0); pos >= 0; pos = nextReference(out, pos + REFERENCE_LENGTH)) {
            // the other bytes stay, so that the reference can be found again
            out[pos + 3] = 0;
            out[pos + 4] = 0;
        }
        return out;
    }

    /**
     * Returns the position of the next reference, or -1. Other bytes may look like a reference.
     * This is harmless, since encoding and decoding find the same ones.
     */
    private static int nextReference(byte[] stream, int from) {
        for (int i = from; i + REFERENCE_LENGTH <= stream.length; i++) {
            if (stream[i] == 0x71 && stream[i + 1] == 0 && (stream[i + 2] & 0xFF) >= 0x7E) {
                return i;
            }
        }
        return -1;
    }

    private static int number(byte[] stream, int pos) {
        return (stream[pos + 2] & 0xFF) << 16 | (stream[pos + 3] & 0xFF) << 8 | stream[pos + 4] & 0xFF;
    }

    /** Predicts references in copied ranges, by how close references in the base have shifted. */
    private final class Predictor {
        private final List<int[]> copies;
        private int nextCopy = 0;
        /** From a number in the base to how much it shifted. Holds until the next key. */
        private final TreeMap<Integer, Integer> shifts = new TreeMap<>();
        private int inBase;
        private int predicted;

        Predictor(List<int[]> someCopies) {
            copies = someCopies;
        }

        /**
         * Predicts the reference at {@code pos}. In a copied range, it is the one in the base, plus the
         * shift of the closest lower reference. In new content, it is the previous reference.
         */
        int predict(int pos) {
            while (nextCopy < copies.size() && copies.get(nextCopy)[0] + copies.get(nextCopy)[2] < pos + REFERENCE_LENGTH) {
                nextCopy++;
            }
            if (nextCopy < copies.size() && copies.get(nextCopy)[0] <= pos) {
                inBase = number(base, copies.get(nextCopy)[1] + pos - copies.get(nextCopy)[0]);
                Map.Entry<Integer, Integer> shift = shifts.floorEntry(inBase);
                predicted = inBase + (shift == null ? 0 : shift.getValue());
            } else {
                inBase = -1; // new content, so guess that it is close to the last one
            }
            return predicted;
        }

        /** Gets the actual reference after each prediction. Keeps its shift if the prediction was wrong. */
        void learn(int actual) {
            if (inBase >= 0 && actual != predicted) {
                shifts.put(inBase, actual - inBase);
            }
            predicted = actual;
        }
    }
}