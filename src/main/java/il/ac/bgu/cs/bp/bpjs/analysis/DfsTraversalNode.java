package il.ac.bgu.cs.bp.bpjs.analysis;

import il.ac.bgu.cs.bp.bpjs.bprogramio.BProgramSyncSnapshotCloner;
import il.ac.bgu.cs.bp.bpjs.exceptions.BPjsRuntimeException;

import java.util.*;

import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListener;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.BEvent;

import java.util.concurrent.ExecutorService;

/**
 * A single node in a program's execution tree. Contains the program's state,
 * and the last event to happen when getting to this state.
 *
 * @author Gera
 * @author Reut
 * @author michael
 */
public class DfsTraversalNode {

    /**
     * Get the initial nod for a run of the passed {@code BPorgram}.
     *
     * @param bp The {@link BProgram} being verified.
     * @param seed The {@link BProgramSyncSnapshot} received from the setup function of {@link BProgram}.
     * @return Initial node for the BProgram run
     * @throws Exception in case there's an error with the executed JavaScript code.
     */
    public static DfsTraversalNode getInitialNode(BProgram bp, BProgramSyncSnapshot seed) throws Exception {
        return new DfsTraversalNode(bp, seed, null);
    }

    /** {@code null} after {@link #release()}, if the state can be rebuilt. */
    private BProgramSyncSnapshot systemState;
    private final BProgram bprog;
    private final Set<BEvent> selectableEvents;
    private final BEvent lastEvent;
    private final Iterator<BEvent> iterator;
    private SavedStates.State saved;
    /** Used for making copies. Kept only while this node is the last one in the path. */
    private byte[] serialized;

    protected DfsTraversalNode(BProgram bp, BProgramSyncSnapshot systemState, BEvent e) {
        this.bprog = bp;
        this.systemState = systemState;
        this.lastEvent = e;

        if (bp != null) {
            selectableEvents = bp.getEventSelectionStrategy().selectableEvents(systemState);
            ArrayList<BEvent> eventOrdered = new ArrayList<>(selectableEvents);
            Collections.shuffle(eventOrdered);
            iterator = eventOrdered.iterator();
        } else {
            selectableEvents = Collections.<BEvent>emptySet();
            iterator = selectableEvents.iterator();
        }

    }

    private String stateString() {

        StringBuilder str = new StringBuilder();
        getSystemState().getBThreadSnapshots().forEach(
                s -> str.append("\t").append(s.toString()).append(" {").append(s.getSyncStatement()).append("} \n"));

        return str.toString();
    }

    @Override
    public String toString() {
        return ((lastEvent != null) ? "\n\tevent: " + lastEvent + "\n" : "") + stateString();
    }

    /**
     * Get a Node object for each possible state of the system after triggering
     * the given event.
     *
     * @param e the selected event
     * @param exSvc The executor service that will run the threads
     * @return State of the BProgram after event {@code e} was selected while
     * the program was at {@code this} node's state.
     * @throws BPjsRuntimeException  In case there's an error running the JavaScript code.
     * 
     * 
     * Note about {@code listeners} - while type-wise these are RUNNER listeners, they won't get
     * the start/stop etc. events, only the event-selected events.
     * 
     * TODO: Make the above note obsolete via refactor of BPjs or the BP paradigm (e.g. using STM)
     * 
     */
    public DfsTraversalNode getNextNode(BEvent e, ExecutorService exSvc) throws BPjsRuntimeException {
        final Exception[] caughtException = new Exception[1];
        final BProgramRunnerListener l = new BProgramRunnerListenerAdapter(){
            @Override
            public void error(BProgram bp, Exception ex) {
                caughtException[0] = ex;
            }
            
        };
        try {
            DfsTraversalNode next = new DfsTraversalNode(bprog, 
                copyState().triggerEvent(e, exSvc, Collections.singletonList(l),bprog.getStorageModificationStrategy())
                           .withStoreChangesApplied(bprog.getStorageModificationStrategy()), e);
            if ( caughtException[0] != null ) {
                if ( caughtException[0] instanceof BPjsRuntimeException ){
                    throw (BPjsRuntimeException)(caughtException[0]);
                } else {
                  throw new BPjsRuntimeException("Exception while reaching for a new node", caughtException[0]);  
                }
            }
            return next;
            
        } catch ( InterruptedException ie ) {
            throw new BPjsRuntimeException("Thread interrupted during event invocaiton", ie);
        }
    }

    /** Returns a new copy of the state, since only one event can be triggered from each copy. */
    private BProgramSyncSnapshot copyState() {
        if (saved == null || !saved.isSerialized()) {
            return BProgramSyncSnapshotCloner.clone(systemState);
        }
        if (serialized == null) {
            serialized = saved.getBytes();
        }
        return saved.rebuild(serialized);
    }

    void setSavedState(SavedStates.State aSavedState) {
        saved = aSavedState;
    }

    /** Called when the search goes deeper. From now on, the state is rebuilt when needed. */
    void release() {
        serialized = null;
        if (saved != null && saved.isSerialized()) {
            systemState = null;
        }
    }

    /**
     * Get the events that can be triggered at the state.
     *
     * @return An iterator for the set of requested and not blocked events.
     */
    public Iterator<BEvent> getEventIterator() {
        return iterator;
    }

    public BEvent getLastEvent() {
        return lastEvent;
    }

    public BProgramSyncSnapshot getSystemState() {
        return (systemState != null) ? systemState : saved.get();
    }

    public Set<BEvent> getSelectableEvents() {
        return selectableEvents;
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + Objects.hash(getSystemState());
        //result = prime * result + Objects.hash(lastEvent);
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null) {
            return false;
        }
        if (!(obj instanceof DfsTraversalNode)) {
            return false;
        }

        DfsTraversalNode other = (DfsTraversalNode) obj;
        if (!Objects.equals(lastEvent, other.getLastEvent())) {
            return false;
        }

        return Objects.equals(getSystemState(), other.getSystemState());
    }

}
