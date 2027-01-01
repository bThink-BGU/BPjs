package il.ac.bgu.cs.bp.bpjs.analysis;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.bprogramio.SnapshotArchive;
import il.ac.bgu.cs.bp.bpjs.internal.StructuralHash;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import java.io.IOException;
import java.util.Arrays;
import org.mozilla.javascript.Context;

/**
 * Compact forms of a b-program's states. Shared by the visited state store and the current
 * path, so that each state is serialized once.
 */
class SavedStates {

    /** A state in a compact form. */
    final class State {
        final long hash;
        /** Kept only for states that cannot be serialized. */
        private final BProgramSyncSnapshot live;
        /** Kept until the state is packed, and while it is the last one used. */
        private byte[] bytes;
        private SnapshotArchive.Item item;

        private State(long aHash, byte[] someBytes, BProgramSyncSnapshot aLiveState) {
            hash = aHash;
            bytes = someBytes;
            live = aLiveState;
        }

        boolean isSerialized() {
            return live == null;
        }

        /** Must be called on states that are kept. */
        void pack() {
            if (isSerialized() && item == null) {
                item = archive.pack(bytes);
                if (this != last) bytes = null;
            }
        }

        /** Returns the serialized state. Only for states that can be serialized. */
        byte[] getBytes() {
            try {
                return (bytes != null) ? bytes : archive.unpack(item);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to read a state: " + ex.getMessage(), ex);
            }
        }

        /** @return a new copy, or the state itself if it cannot be serialized. */
        BProgramSyncSnapshot get() {
            return isSerialized() ? rebuild(getBytes()) : live;
        }

        /** @param someBytes the result of {@link #getBytes()} */
        BProgramSyncSnapshot rebuild(byte[] someBytes) {
            try {
                return archive.deserialize(someBytes);
            } catch (IOException | ClassNotFoundException ex) {
                throw new IllegalStateException("Failed to read a state: " + ex.getMessage(), ex);
            }
        }
    }

    private SnapshotArchive archive;
    // Consecutive calls usually ask about the same state.
    private BProgramSyncSnapshot lastSnapshot;
    private State last;

    /**
     * Keeps the start state as a live object. It may differ from its copies, e.g. if it refers
     * to {@code bp.eventSets}. All other states are created from copies.
     */
    void keepLive(BProgramSyncSnapshot startState) {
        last = new State(hash(startState), null, startState);
        lastSnapshot = startState;
    }

    /** Returns the compact form of a state, or keeps the state itself if it cannot be serialized. */
    State of(BProgramSyncSnapshot snapshot) {
        if (snapshot == lastSnapshot) return last;
        if (archive == null) {
            archive = new SnapshotArchive(snapshot.getBProgram());
        }
        if (last != null && last.item != null) {
            last.bytes = null;
        }
        long hash = hash(snapshot);
        try {
            last = new State(hash, archive.serialize(snapshot), null);
        } catch (IOException | RuntimeException ex) {
            last = new State(hash, null, snapshot);
        }
        lastSnapshot = snapshot;
        return last;
    }

    /** @return {@code true} if {@code state} equals the last state passed to {@link #of}. */
    boolean isLast(State state) {
        if (state == last) return true;
        if (state.hash != last.hash) return false;
        if (!state.isSerialized()) return state.live.equals(lastSnapshot);
        byte[] stateBytes = state.getBytes();
        return Arrays.equals(stateBytes, last.bytes) || state.rebuild(stateBytes).equals(lastSnapshot);
    }


    /** Adds the position and variables of each b-thread to the hash code of the state. */
    private static long hash(BProgramSyncSnapshot snapshot) {
        try (Context cx = BPjs.enterRhinoContext()) {
            long hash = snapshot.hashCode();
            for (BThreadSyncSnapshot bt : snapshot.getBThreadSnapshots()) {
                hash += StructuralHash.mix(bt.getName().hashCode() + StructuralHash.of(bt.getContinuation()));
            }
            return hash;
        }
    }
}
