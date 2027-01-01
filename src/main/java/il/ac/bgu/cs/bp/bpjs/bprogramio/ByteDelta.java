package il.ac.bgu.cs.bp.bpjs.bprogramio;

import java.io.ByteArrayOutputStream;
import java.io.StreamCorruptedException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Encodes byte arrays as differences from a base array. Finds shared content
 * even if it moved. Immutable and thread-safe.
 *
 * <p>Format: repeated [new byte count, new bytes, copy position, copy length],
 * ending after new bytes. Numbers are varints, low bits first.
 */
final class ByteDelta {

    /** Shortest range worth copying. */
    private static final int BLOCK = 16;

    /** Distance between the starts of indexed blocks. */
    private static final int STEP = 4;

    private final byte[] base;

    /** Hash table of block positions in {@link #base}, plus 1. Zero is empty. */
    private final int[] index;


    ByteDelta(byte[] aBase) {
        base = aBase;
        int blockCount = Math.max(0, (base.length - BLOCK) / STEP + 1);
        index = new int[Integer.highestOneBit(Math.max(blockCount, 4)) * 4];
        for (int pos = 0; pos + BLOCK <= base.length; pos += STEP) {
            int cell = cellFor(base, pos);
            if (index[cell] == 0) {
                index[cell] = pos + 1;
            }
        }
    }

    /** Returns {@code target} as its difference from the base, in the format above. */
    byte[] encode(byte[] target) {
        return encode(target, new ArrayList<>());
    }

    /** @param copies gets the copied ranges, as [target position, base position, length]. */
    byte[] encode(byte[] target, List<int[]> copies) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int pending = 0;    // first target byte not written yet
        int copyEnd = 0;    // end of the last copied range, in base
        int pos = 0;

        while (pos + BLOCK <= target.length) {
            // continue the last copy, in case bytes were only replaced
            int from = copyEnd + (pos - pending);
            int length = matchLength(from, target, pos);

            int indexed = index[cellFor(target, pos)] - 1;
            if (indexed >= 0) {
                int indexedLength = matchLength(indexed, target, pos);
                if (indexedLength > length) {
                    from = indexed;
                    length = indexedLength;
                }
            }

            if (length < BLOCK) {
                pos++;
                continue;
            }

            int start = pos;
            while (start > pending && from > 0 && base[from - 1] == target[start - 1]) {
                start--;
                from--;
                length++;
            }
            writeNumber(out, start - pending);
            out.write(target, pending, start - pending);
            writeNumber(out, from);
            writeNumber(out, length);
            copies.add(new int[]{start, from, length});

            pos = start + length;
            pending = pos;
            copyEnd = from + length;
        }

        writeNumber(out, target.length - pending);
        out.write(target, pending, target.length - pending);
        return out.toByteArray();
    }

    /** Reverses {@link #encode(byte[])}, reading {@code delta} from {@code offset} to its end. */
    byte[] decode(byte[] delta, int offset, int targetLength) throws StreamCorruptedException {
        return decode(delta, offset, targetLength, new ArrayList<>());
    }

    /** @param copies gets the same ranges as in {@link #encode(byte[], List)}. */
    byte[] decode(byte[] delta, int offset, int targetLength, List<int[]> copies) throws StreamCorruptedException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(32, Math.min(targetLength, base.length + delta.length)));
        Reader in = new Reader(delta, offset);
        while (true) {
            int newBytes = in.readNumber();
            checkValid(newBytes <= delta.length - in.pos && newBytes <= targetLength - out.size());
            out.write(delta, in.pos, newBytes);
            in.pos += newBytes;
            if (in.pos == delta.length) {
                break;
            }
            int from = in.readNumber();
            int length = in.readNumber();
            checkValid(from <= base.length && length <= base.length - from && length <= targetLength - out.size());
            copies.add(new int[]{out.size(), from, length});
            out.write(base, from, length);
        }
        checkValid(out.size() == targetLength);
        return out.toByteArray();
    }

    /** Returns how many bytes are equal, from {@code from} in the base and {@code pos} in the target. */
    private int matchLength(int from, byte[] target, int pos) {
        if (from < 0 || from >= base.length) {
            return 0;
        }
        int firstDifference = Arrays.mismatch(base, from, base.length, target, pos, target.length);
        return firstDifference >= 0 ? firstDifference : Math.min(base.length - from, target.length - pos);
    }

    /** @return the cell of a base block with the same content, or the empty cell for it. */
    private int cellFor(byte[] array, int pos) {
        long hash = 0;
        for (int i = pos; i < pos + BLOCK; i++) {
            hash = hash * 0x100000001B3L + array[i];
        }
        hash *= 0x9E3779B97F4A7C15L;
        int cell = (int) (hash >>> 32) & (index.length - 1);
        while (index[cell] != 0
                && !Arrays.equals(base, index[cell] - 1, index[cell] - 1 + BLOCK, array, pos, pos + BLOCK)) {
            cell = (cell + 1) & (index.length - 1);
        }
        return cell;
    }

    static void writeNumber(ByteArrayOutputStream out, int number) {
        while (number > 127) {
            out.write(number & 127 | 128);
            number >>>= 7;
        }
        out.write(number);
    }

    static void checkValid(boolean condition) throws StreamCorruptedException {
        if (!condition) {
            throw new StreamCorruptedException("The saved data is damaged");
        }
    }

    static final class Reader {
        final byte[] source;
        int pos;

        Reader(byte[] aSource, int start) {
            source = aSource;
            pos = start;
        }

        int readNumber() throws StreamCorruptedException {
            long number = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                checkValid(pos < source.length);
                byte b = source[pos++];
                number |= (long) (b & 127) << shift;
                if (b >= 0) {
                    checkValid(number <= Integer.MAX_VALUE);
                    return (int) number;
                }
            }
            throw new StreamCorruptedException("The saved data is damaged");
        }
    }
}
