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

import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A visited state store that looks at the entire state of the b-program. To save memory,
 * states are kept as differences from the first one, and not as live objects.
 *
 * @author achiya
 */
public class BProgramSnapshotVisitedStateStore implements VisitedStateStore {

    private static final class Entry {
        final SavedStates.State state;
        /** Another state with the same hash. */
        final Entry next;

        Entry(SavedStates.State aState, Entry nextEntry) {
            state = aState;
            next = nextEntry;
        }
    }

    private final Map<Long, Entry> visited = new HashMap<>();
    private SavedStates savedStates = new SavedStates();
    private long count = 0;

    /** Shares saved states with the verifier. Must be called when this store is empty. */
    void setSavedStates(SavedStates someSavedStates) {
        savedStates = someSavedStates;
    }

    /**
     * @return copies of the visited states. All of them are rebuilt, so this may take
     *         long and use much memory.
     */
    public Set<BProgramSyncSnapshot> getStates() {
        Set<BProgramSyncSnapshot> states = new HashSet<>();
        for (Entry first : visited.values()) {
            for (Entry e = first; e != null; e = e.next) {
                states.add(e.state.get());
            }
        }
        return states;
    }

    @Override
    public void store(BProgramSyncSnapshot bpss) {
        if (isVisited(bpss)) return;
        SavedStates.State state = savedStates.of(bpss);
        state.pack();
        visited.put(state.hash, new Entry(state, visited.get(state.hash)));
        count++;
    }

    @Override
    public boolean isVisited(BProgramSyncSnapshot bpss) {
        for (Entry e = visited.get(savedStates.of(bpss).hash); e != null; e = e.next) {
            if (savedStates.isLast(e.state)) return true;
        }
        return false;
    }

    @Override
    public void clear() {
        visited.clear();
        savedStates = new SavedStates();
        count = 0;
    }

    @Override
    public long getVisitedStateCount() {
        return count;
    }

    @Override
    public String toString() {
        return "[BProgramSnapshotVisitedStateStore visitedStateCount:" + count + ']';
    }
}
