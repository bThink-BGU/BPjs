package il.ac.bgu.cs.bp.bpjs.bprogramio;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.StreamCorruptedException;
import java.io.UncheckedIOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * A b-program's serialized global scope. Data saved using a baseline holds only
 * what differs from it, and can only be read using the same baseline. Setting up
 * the same b-program again may create a different one, so keep {@link #toBytes()}
 * with the saved data. Immutable and thread-safe.
 *
 * @see BProgramIO#captureBaseline()
 */
public final class SerializationBaseline {

    private static final int BASELINE_MAGIC = 0x42506A42; // "BPjB"
    private static final int DATA_MAGIC = 0x42506A44;     // "BPjD"
    private static final byte VERSION = 1;
    private static final int FINGERPRINT_LENGTH = 32;     // SHA-256

    /** The global scope when captured. Fits snapshots from regular runs. */
    private final byte[] original;

    /**
     * The global scope after one copy. Rhino writes built-in properties
     * differently after the first copy, so this fits snapshots from verification.
     */
    private final byte[] copied;

    private final byte[] fingerprint;
    private final StreamDelta[] forms;

    SerializationBaseline(byte[] anOriginal, byte[] aCopied) {
        original = anOriginal;
        copied = aCopied;
        fingerprint = fingerprintOf(original, copied);
        forms = new StreamDelta[]{new StreamDelta(original), new StreamDelta(copied)};
    }

    /**
     * @return bytes to store, for {@link #fromBytes(byte[])}.
     */
    public byte[] toBytes() {
        return write(out -> {
            out.writeInt(BASELINE_MAGIC);
            out.writeByte(VERSION);
            out.write(fingerprint);
            out.writeInt(original.length);
            out.write(original);
            out.writeInt(copied.length);
            out.write(forms[0].encode(copied));
        });
    }

    /**
     * @param bytes the result of {@link #toBytes()}
     * @return the baseline
     * @throws StreamCorruptedException if {@code bytes} is not a valid baseline
     */
    public static SerializationBaseline fromBytes(byte[] bytes) throws IOException {
        try {
            ByteBuffer in = ByteBuffer.wrap(bytes);
            readStart(in, BASELINE_MAGIC, "a serialization baseline");
            byte[] expectedFingerprint = readBytes(in, FINGERPRINT_LENGTH);
            byte[] original = readBytes(in, in.getInt());
            int copiedLength = in.getInt();
            byte[] copied = new StreamDelta(original).decode(bytes, in.position(), copiedLength);
            if (!Arrays.equals(expectedFingerprint, fingerprintOf(original, copied))) {
                throw new StreamCorruptedException("The serialization baseline is damaged");
            }
            return new SerializationBaseline(original, copied);
        } catch (BufferUnderflowException ex) {
            throw new StreamCorruptedException("The serialization baseline is incomplete");
        }
    }

    /** Returns {@code data} as its difference from the original or the copied form, the shorter of the two. */
    byte[] encode(byte[] data) {
        byte[] fromOriginal = forms[0].encode(data);
        byte[] fromCopied = forms[1].encode(data);
        boolean useOriginal = fromOriginal.length <= fromCopied.length;
        return write(out -> {
            out.writeInt(DATA_MAGIC);
            out.writeByte(VERSION);
            out.write(fingerprint);
            out.writeByte(useOriginal ? 0 : 1);
            out.writeInt(data.length);
            out.writeInt(checksum(data));
            out.write(useOriginal ? fromOriginal : fromCopied);
        });
    }

    /**
     * Reverses {@link #encode(byte[])}.
     *
     * @throws IllegalArgumentException if the data was saved using another baseline
     * @throws StreamCorruptedException if the data is not valid
     */
    byte[] decode(byte[] saved) throws StreamCorruptedException {
        try {
            ByteBuffer in = ByteBuffer.wrap(saved);
            readStart(in, DATA_MAGIC, "data that was saved using a serialization baseline");
            if (!Arrays.equals(fingerprint, readBytes(in, FINGERPRINT_LENGTH))) {
                throw new IllegalArgumentException("The data was saved using another serialization baseline");
            }
            byte form = in.get();
            int length = in.getInt();
            int expectedChecksum = in.getInt();
            if (form < 0 || form >= forms.length || length < 0) {
                throw new StreamCorruptedException("The saved data is damaged");
            }
            byte[] data = forms[form].decode(saved, in.position(), length);
            if (checksum(data) != expectedChecksum) {
                throw new StreamCorruptedException("The saved data is damaged");
            }
            return data;
        } catch (BufferUnderflowException ex) {
            throw new StreamCorruptedException("The saved data is incomplete");
        }
    }

    /** Checks that the data starts with {@code magic} and a known version. */
    private static void readStart(ByteBuffer in, int magic, String expected) throws StreamCorruptedException {
        if (in.getInt() != magic) {
            throw new StreamCorruptedException("This is not " + expected);
        }
        byte version = in.get();
        if (version != VERSION) {
            throw new StreamCorruptedException("Unknown format version: " + version);
        }
    }

    private static byte[] readBytes(ByteBuffer in, int length) {
        if (length < 0 || length > in.remaining()) {
            throw new BufferUnderflowException();
        }
        byte[] out = new byte[length];
        in.get(out);
        return out;
    }

    private static int checksum(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }

    private static byte[] fingerprintOf(byte[] original, byte[] copied) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(ByteBuffer.allocate(4).putInt(original.length).array());
            digest.update(original);
            digest.update(copied);
            return digest.digest();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Every Java platform must support SHA-256", ex);
        }
    }

    private interface Writing {
        void writeTo(DataOutputStream out) throws IOException;
    }

    private static byte[] write(Writing writing) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writing.writeTo(out);
        } catch (IOException ex) {
            // all writes are in-memory.
            throw new UncheckedIOException(ex);
        }
        return bytes.toByteArray();
    }
}
