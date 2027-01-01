package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Keeps snapshots of a b-program in memory, as differences from the first one. What an
 * instance creates can only be read by that instance. Not thread-safe.
 */
public class SnapshotArchive {

    /** A snapshot kept by a {@link SnapshotArchive}. */
    public static final class Item {
        private final byte[] difference;
        private final int length;

        private Item(byte[] aDifference, int aLength) {
            difference = aDifference;
            length = aLength;
        }

        /** @return number of bytes used for the snapshot's data. */
        public int size() {
            return difference.length;
        }
    }

    private final BProgramIO io;
    private StreamDelta base;

    public SnapshotArchive(BProgram bprogram) {
        io = BProgramIO.forCopying(bprogram);
    }

    /**
     * @param snapshot a snapshot of the b-program
     * @return its serialized form. Equal snapshots usually have the same one, but not always.
     * @throws IOException if the snapshot cannot be serialized
     */
    public byte[] serialize(BProgramSyncSnapshot snapshot) throws IOException {
        List<BThreadSyncSnapshot> bthreads = new ArrayList<>(snapshot.getBThreadSnapshots());
        bthreads.sort(Comparator.comparing(BThreadSyncSnapshot::getName));
        return io.serialize(new BProgramSyncSnapshot(snapshot.getBProgram(), new LinkedHashSet<>(bthreads),
            snapshot.getDataStore(), snapshot.getExternalEvents(), snapshot.getViolationTag(),
            snapshot.getStoreChanges()));
    }

    /**
     * @param serialized the result of {@link #serialize(BProgramSyncSnapshot)}
     * @return a compact form of it
     */
    public Item pack(byte[] serialized) {
        if (base == null) {
            base = new StreamDelta(serialized);
        }
        return new Item(base.encode(serialized), serialized.length);
    }

    /** Reverses {@link #pack(byte[])}. */
    public byte[] unpack(Item item) throws IOException {
        return base.decode(item.difference, 0, item.length);
    }

    /** Reverses {@link #serialize(BProgramSyncSnapshot)}. */
    public BProgramSyncSnapshot deserialize(byte[] serialized) throws IOException, ClassNotFoundException {
        return io.deserialize(serialized);
    }
}
