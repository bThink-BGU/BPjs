/*
 * The MIT License
 *
 * Copyright 2017 michael.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package il.ac.bgu.cs.bp.bpjs.analysis;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.bprogramio.SnapshotArchive;
import il.ac.bgu.cs.bp.bpjs.internal.StructuralHash;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.mozilla.javascript.Context;

/**
 * A visited state store that looks at the entire state of the b-program. To save memory,
 * states are kept as differences from the first one, and not as live objects.
 *
 * @author achiya
 */
public class BProgramSnapshotVisitedStateStore implements VisitedStateStore {

    private static final class Entry {
        /** {@code null} for states that cannot be serialized. */
        final SnapshotArchive.Item item;
        final BProgramSyncSnapshot live;
        /** Another state with the same hash. */
        final Entry next;

        Entry(SnapshotArchive.Item anItem, BProgramSyncSnapshot aLiveState, Entry nextEntry) {
            item = anItem;
            live = aLiveState;
            next = nextEntry;
        }
    }

    private final Map<Long, Entry> visited = new HashMap<>();
    private SnapshotArchive archive;
    private long count = 0;

    // The last state used. The verifier looks up a state, and then stores it.
    private BProgramSyncSnapshot current;
    private long currentHash;
    /** {@code null} if {@link #current} cannot be serialized. */
    private byte[] currentBytes;

    /**
     * @return copies of the visited states. All of them are rebuilt, so this may take
     *         long and use much memory.
     */
    public Set<BProgramSyncSnapshot> getStates() {
        Set<BProgramSyncSnapshot> states = new HashSet<>();
        for (Entry first : visited.values()) {
            for (Entry e = first; e != null; e = e.next) {
                states.add(stateOf(e));
            }
        }
        return states;
    }

    private BProgramSyncSnapshot stateOf(Entry e) {
        try {
            return (e.item == null) ? e.live : archive.deserialize(archive.unpack(e.item));
        } catch (IOException | ClassNotFoundException ex) {
            throw new IllegalStateException("Failed to read a visited state: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void store(BProgramSyncSnapshot bpss) {
        if (isVisited(bpss)) return;
        Entry next = visited.get(currentHash);
        visited.put(currentHash, (currentBytes != null)
            ? new Entry(archive.pack(currentBytes), null, next)
            : new Entry(null, bpss, next));
        count++;
    }

    @Override
    public boolean isVisited(BProgramSyncSnapshot bpss) {
        setCurrent(bpss);
        try {
            for (Entry e = visited.get(currentHash); e != null; e = e.next) {
                if (isCurrent(e)) return true;
            }
            return false;
        } catch (IOException | ClassNotFoundException ex) {
            throw new IllegalStateException("Failed to read a visited state: " + ex.getMessage(), ex);
        }
    }

    private boolean isCurrent(Entry e) throws IOException, ClassNotFoundException {
        if (e.item == null) return e.live.equals(current);
        byte[] bytes = archive.unpack(e.item);
        return Arrays.equals(bytes, currentBytes) || archive.deserialize(bytes).equals(current);
    }

    private void setCurrent(BProgramSyncSnapshot bpss) {
        if (bpss == current) return;
        if (archive == null) {
            archive = new SnapshotArchive(bpss.getBProgram());
        }
        currentHash = hash(bpss);
        try {
            currentBytes = archive.serialize(bpss);
        } catch (IOException | RuntimeException ex) {
            currentBytes = null;
        }
        current = bpss;
    }

    private static long hash(BProgramSyncSnapshot bpss) {
        try (Context cx = BPjs.enterRhinoContext()) {
            long hash = bpss.hashCode();
            for (BThreadSyncSnapshot bt : bpss.getBThreadSnapshots()) {
                hash += StructuralHash.mix(bt.getName().hashCode() + StructuralHash.of(bt.getContinuation()));
            }
            return hash;
        }
    }

    @Override
    public void clear() {
        visited.clear();
        archive = null;
        current = null;
        currentBytes = null;
        count = 0;
    }

    @Override
    public long getVisitedStateCount() {
        return count;
    }

    @Override
    public String toString() {
        return "[BProgramSnapshotVisitedStateStore visited:" + count + ']';
    }
}
