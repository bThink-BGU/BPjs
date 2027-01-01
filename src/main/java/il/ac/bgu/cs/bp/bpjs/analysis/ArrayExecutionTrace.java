/*
 * The MIT License
 *
 * Copyright 2019 michael.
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

import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 *
 * An {@link ArrayList}-backed {@link ExecutionTrace} implementation. Allows for
 * relatively efficient runs in stack-based traversals.
 * 
 * @author michael
 */
public class ArrayExecutionTrace implements ExecutionTrace {
    
    private final ArrayList<ExecutionTrace.Entry> stack = new ArrayList<>();
    
    private int cycleToIndex = -1;
    
    private final BProgram bprogram;
    
    /** When {@code null}, all states are kept as live objects. */
    private final SavedStates savedStates;

    /** An entry whose state can be kept in a compact form only. */
    private static final class SavedEntry extends Entry {
        final SavedStates.State saved;
        private final Set<String> hotBThreadNames;
        /** {@code null} after {@link #release()}. */
        private BProgramSyncSnapshot live;
        /** Prevents rebuilding states that the user still holds. */
        private WeakReference<BProgramSyncSnapshot> recent;

        SavedEntry( BProgramSyncSnapshot aState, SavedStates.State aSavedState ) {
            super(null);
            live = aState;
            recent = new WeakReference<>(aState);
            saved = aSavedState;
            hotBThreadNames = hotBThreadNames(aState);
        }

        /** Called when the search goes deeper. From now on, the state is rebuilt when needed. */
        void release() {
            saved.pack();
            live = null;
        }

        @Override
        public BProgramSyncSnapshot getState() {
            BProgramSyncSnapshot state = (live != null) ? live : recent.get();
            if ( state == null ) {
                state = saved.get();
                recent = new WeakReference<>(state);
            }
            return state;
        }

        @Override
        public Set<String> getHotBThreadNames() {
            return hotBThreadNames;
        }
    }

    public ArrayExecutionTrace( BProgram aBProgram ) {
        this(aBProgram, null);
    }

    ArrayExecutionTrace( BProgram aBProgram, SavedStates someSavedStates ) {
        bprogram = aBProgram;
        savedStates = someSavedStates;
    }
    
    @Override
    public BProgram getBProgram() {
        return bprogram;
    }
    
    @Override
    public int getStateCount() {
        return stack.size();
    }

    @Override
    public BProgramSyncSnapshot getLastState() {
        return stack.get(stack.size()-1).getState();
    }
    
    @Override
    public Optional<BEvent> getLastEvent() {
        if ( stack.size() < 2 ) {
            return Optional.empty();
        } else {
            return stack.get(stack.size()-(isCyclic()?1:2)).getEvent();         
        }
    }
    
    @Override
    public List<Entry> getNodes() {
        return Collections.unmodifiableList(stack);
    }

    @Override
    public boolean isCyclic() {
        return cycleToIndex != -1;
    }

    @Override
    public int getCycleToIndex() {
        return cycleToIndex;
    }

    @Override
    public List<Entry> getFinalCycle() {
        if ( isCyclic() ) {
            return stack.subList(cycleToIndex, stack.size());
        } else {
            return Collections.emptyList();
        }
    }
    
    public void push( BProgramSyncSnapshot aState ) {
        // There is no state when the last event caused an error.
        stack.add( (savedStates == null || aState == null) ? new Entry(aState)
                                                           : new SavedEntry(aState, savedStates.of(aState)) );
    }

    public Entry pop() {
        cycleToIndex = -1;
        return stack.remove(stack.size()-1);
    }

    /** From now on, keep the last state only in its compact form. */
    void releaseLastState() {
        Entry e = stack.get(stack.size()-1);
        if ( e instanceof SavedEntry ) {
            ((SavedEntry)e).release();
        }
    }

    public void advance( BEvent anEvent, BProgramSyncSnapshot nextState ){
        stack.get(stack.size()-1).setEvent(anEvent);
        push( nextState );
        cycleToIndex = -1;
    }
    
    public void cycleTo( BEvent anEvent, int aCycleToIndex ) {
        stack.get(stack.size()-1).setEvent(anEvent);
        cycleToIndex = aCycleToIndex;
    }
    
    public int indexOf( BProgramSyncSnapshot bpss ) {
        if ( savedStates != null ) {
            savedStates.of(bpss);
        }
        for ( int i=0; i<stack.size(); i++ ) {
            Entry e = stack.get(i);
            boolean eq = (e instanceof SavedEntry) ? savedStates.isLast(((SavedEntry)e).saved)
                                                   : bpss.equals(e.getState());
            if ( eq ) {
                return i;
            }
        }
        return -1;
    }

    public void clear() {
        stack.clear();
        cycleToIndex=-1;
    }
    
}
