/*
 * The MIT License
 *
 * Copyright 2017 BGU.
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
package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.SyncStatement;
import il.ac.bgu.cs.bp.bpjs.model.BThreadSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.execution.jsproxy.MapProxy;
import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.SafetyViolationTag;
import il.ac.bgu.cs.bp.bpjs.model.StorageConsolidationResult;
import il.ac.bgu.cs.bp.bpjs.model.StorageConsolidationResult.Conflict;
import il.ac.bgu.cs.bp.bpjs.model.StorageConsolidationResult.Success;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;

/**
 * Serializes and de-serializes objects that contain {@link BProgram}-related
 * objects.
 *
 * @author michael
 */
public class BProgramIO {

    private static class Header implements java.io.Serializable {

        public Header(int bthreadCount, int externalEventCount, SafetyViolationTag fa) {
            this.bthreadCount = bthreadCount;
            this.externalEventCount = externalEventCount;
            this.fa = fa;
        }

        final int bthreadCount;
        final int externalEventCount;
        final SafetyViolationTag fa;
    }

    private final BProgram bprogram;
    private final Set<SerializationStubber> stubbers = new HashSet<>();
    
    /** When {@code true}, serialized forms can only be read by {@code this}. */
    private final boolean copyOnly;

    public BProgramIO(BProgram bprogram) {
        this(bprogram, false);
    }
    
    private BProgramIO(BProgram bprogram, boolean isCopyOnly) {
        this.bprogram = bprogram;
        copyOnly = isCopyOnly;
        for ( var f : BPjs.getRegisteredStubberFactories() ) {
            stubbers.add( f.build(bprogram) );
        }
        if ( copyOnly ) {
            stubbers.add( new SharedCodeStubber() );
        }
    }
    
    /**
     * Creates an instance for in-memory copies. Copied functions share the
     * code of the original ones, so <strong>only the returned instance can read what
     * it writes</strong>. Not thread-safe.
     * 
     * @param bprogram the program whose objects are copied.
     * @return an instance for making copies.
     */
    public static BProgramIO forCopying(BProgram bprogram) {
        return new BProgramIO(bprogram, true);
    }
    public byte[] serialize(BProgramSyncSnapshot bpss) throws IOException {
        try (Context cx = BPjs.enterRhinoContext()) {
            try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                BPJSStubOutputStream outs = newOutputStream(bytes)
            ) {
                writeSnapshot(bpss, bpss.getBThreadSnapshots(), outs);
                outs.flush();

                return bytes.toByteArray();
            }
        }
    }

    public BProgramSyncSnapshot deserialize(byte[] bytes) throws IOException, ClassNotFoundException {
        try (Context cx = BPjs.enterRhinoContext()) {
            try (BPJSStubInputStream in = newInputStream(new ByteArrayInputStream(bytes))
            ) {
                return readSnapshot(in);
            }
        }
    }
    
    public byte[] serializeBThread(BThreadSyncSnapshot btss) {
        try (Context cx = BPjs.enterRhinoContext()) {
            try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                BPJSStubOutputStream outs = newOutputStream(bytes) 
            ) {
                writeBThreadSnapshot(btss, outs);
                outs.flush();
                return bytes.toByteArray();
                
            } catch (IOException ex) {
                // all read/writes are in-memory.
                throw new RuntimeException("IO exception serializing a b-thread:"+ex.getMessage(), ex);
            }
        }   
    }
    
    public BThreadSyncSnapshot deserializeBThread( byte[] serializedBT, Map<String,Object> bprogramDataStore  ) {
        try (Context cx = BPjs.enterRhinoContext()) {
            try (BPJSStubInputStream sis = newInputStream(new ByteArrayInputStream(serializedBT))) {
                return readBThreadSnapshot(sis, bprogramDataStore);
            } catch (ClassNotFoundException|IOException ex) {
                throw new RuntimeException("Error reading a serialized b-thread: " + ex.getMessage(), ex );
            }
        }
    }
    
    /**
     * Captures the current global scope, so that saved data does not have to repeat
     * it. Call right after {@link BProgram#setup()}; later baselines may save less.
     * 
     * @return a baseline, to be passed when saving and when loading.
     * @throws IOException if the global scope cannot be serialized.
     * @throws IllegalStateException if the b-program was not set up yet.
     */
    public SerializationBaseline captureBaseline() throws IOException {
        Scriptable globalScope = bprogram.getGlobalScope();
        if ( globalScope == null ) {
            throw new IllegalStateException("Cannot capture a baseline before the b-program is set up.");
        }
        
        byte[] original = write( outs -> outs.writeObject(globalScope) );
        byte[] copied;
        try {
            Object copy = read( original, in -> in.readObject() );
            copied = write( outs -> outs.writeObject(copy) );
        } catch ( ClassNotFoundException ex ) {
            throw new IOException("Error copying the global scope: " + ex.getMessage(), ex);
        }
        return new SerializationBaseline(original, copied);
    }
    
    /**
     * Serializes a snapshot as its difference from a baseline.
     * @param bpss the snapshot
     * @param baseline needed again for loading.
     * @return bytes for {@link #deserialize(byte[], SerializationBaseline)}.
     * @throws IOException if the snapshot cannot be serialized.
     */
    public byte[] serialize(BProgramSyncSnapshot bpss, SerializationBaseline baseline) throws IOException {
        // fixed order, so that similar snapshots have similar bytes
        List<BThreadSyncSnapshot> bthreads = new ArrayList<>(bpss.getBThreadSnapshots());
        bthreads.sort( Comparator.comparing(BThreadSyncSnapshot::getName) );
        Scriptable globalScope = bthreads.isEmpty() ? bprogram.getGlobalScope() 
                                                    : globalScopeOf(bthreads.get(0).getScope());
        return baseline.encode( write(outs -> {
            outs.writeObject(globalScope);
            writeSnapshot(bpss, bthreads, outs);
        }));
    }
    
    /**
     * Reverses {@link #serialize(BProgramSyncSnapshot, SerializationBaseline)}.
     * @param bytes the serialized snapshot
     * @param baseline the baseline used for serializing.
     * @return the snapshot
     * @throws IOException if the data is damaged.
     * @throws ClassNotFoundException if a serialized class is missing.
     * @throws IllegalArgumentException if another baseline was used.
     */
    public BProgramSyncSnapshot deserialize(byte[] bytes, SerializationBaseline baseline) throws IOException, ClassNotFoundException {
        return read( baseline.decode(bytes), in -> {
            in.readObject(); // global scope
            return readSnapshot(in);
        });
    }
    
    /**
     * Serializes a b-thread as its difference from a baseline.
     * @param btss the b-thread
     * @param baseline needed again for loading.
     * @return bytes for {@link #deserializeBThread(byte[], Map, SerializationBaseline)}.
     * @throws IOException if the b-thread cannot be serialized.
     */
    public byte[] serializeBThread(BThreadSyncSnapshot btss, SerializationBaseline baseline) throws IOException {
        return baseline.encode( write(outs -> {
            outs.writeObject(globalScopeOf(btss.getScope()));
            writeBThreadSnapshot(btss, outs);
        }));
    }
    
    /**
     * Reverses {@link #serializeBThread(BThreadSyncSnapshot, SerializationBaseline)}.
     * @param bytes the serialized b-thread
     * @param bprogramDataStore the store the b-thread will use.
     * @param baseline the baseline used for serializing.
     * @return the b-thread
     * @throws IOException if the data is damaged.
     * @throws ClassNotFoundException if a serialized class is missing.
     * @throws IllegalArgumentException if another baseline was used.
     */
    public BThreadSyncSnapshot deserializeBThread(byte[] bytes, Map<String,Object> bprogramDataStore, SerializationBaseline baseline) throws IOException, ClassNotFoundException {
        return read( baseline.decode(bytes), in -> {
            in.readObject(); // global scope
            return readBThreadSnapshot(in, bprogramDataStore);
        });
    }
    
    /**
     * Serializes a function as its difference from a baseline, with the current
     * values of the variables it can access.
     * @param aFunction the function
     * @param baseline needed again for loading.
     * @return bytes for {@link #deserializeFunction(byte[], SerializationBaseline)}.
     * @throws IOException if the function cannot be serialized.
     */
    public byte[] serializeFunction(Function aFunction, SerializationBaseline baseline) throws IOException {
        return baseline.encode( write(outs -> {
            outs.writeObject(globalScopeOf(aFunction));
            outs.writeObject(aFunction);
        }));
    }
    
    /**
     * Reverses {@link #serializeFunction(Function, SerializationBaseline)}. The
     * function gets its own copy of the global scope.
     * @param bytes the serialized function
     * @param baseline the baseline used for serializing.
     * @return the function
     * @throws IOException if the data is damaged.
     * @throws ClassNotFoundException if a serialized class is missing.
     * @throws IllegalArgumentException if another baseline was used.
     */
    public Function deserializeFunction(byte[] bytes, SerializationBaseline baseline) throws IOException, ClassNotFoundException {
        return read( baseline.decode(bytes), in -> {
            in.readObject(); // global scope
            return (Function) in.readObject();
        });
    }
    
    /**
     * Create a properly stubbed output stream.
     * @param downstream The stream to write into.
     * @return A stubbed stream, based on BPjs's registered stub factories.
     * @throws IOException 
     */
    public BPJSStubOutputStream newOutputStream(OutputStream downstream) throws IOException {
        return new BPJSStubOutputStream(downstream, stubbers);
    }
    
    /**
     * Create a properly stubbed input stream
     * @param upstream the stream to read from
     * @return an input stream that de-stubs stream stubs.
     * @throws IOException 
     */
    public BPJSStubInputStream newInputStream(InputStream upstream) throws IOException {
        return new BPJSStubInputStream(upstream, stubbers);
    }
    
    private interface Writing {
        void writeTo(BPJSStubOutputStream outs) throws IOException;
    }
    
    private interface Reading<T> {
        T readFrom(BPJSStubInputStream in) throws IOException, ClassNotFoundException;
    }
    
    private void validateNotCopyOnly() {
        if ( copyOnly ) {
            throw new IllegalStateException("Instances made for copying cannot use a baseline.");
        }
    }
    
    private byte[] write(Writing writing) throws IOException {
        validateNotCopyOnly();
        try (Context cx = BPjs.enterRhinoContext();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             BPJSStubOutputStream outs = newOutputStream(bytes)
        ) {
            writing.writeTo(outs);
            outs.flush();
            return bytes.toByteArray();
        }
    }
    
    private <T> T read(byte[] bytes, Reading<T> reading) throws IOException, ClassNotFoundException {
        validateNotCopyOnly();
        try (Context cx = BPjs.enterRhinoContext();
             BPJSStubInputStream in = newInputStream(new ByteArrayInputStream(bytes))
        ) {
            return reading.readFrom(in);
        }
    }
    
    /** Copied b-threads have their own global scope, so it is found through the parents. */
    private static Scriptable globalScopeOf(Scriptable aScope) {
        Scriptable scope = aScope;
        while ( scope.getParentScope() != null ) {
            scope = scope.getParentScope();
        }
        return scope;
    }
    
    /** Writes a header, the store, the b-threads, the external events, and the pending store changes. */
    private void writeSnapshot(BProgramSyncSnapshot bpss, Collection<BThreadSyncSnapshot> bthreads, BPJSStubOutputStream outs) throws IOException {
        outs.writeObject(new Header(bthreads.size(), bpss.getExternalEvents().size(), bpss.getViolationTag()));

        outs.writeObject(bpss.getDataStore());

        for (BThreadSyncSnapshot bss : bthreads) {
            writeBThreadSnapshot(bss, outs);
        }

        for (BEvent ee : bpss.getExternalEvents()) {
            outs.writeObject(ee);
        }

        outs.writeObject(toSavedForm(bpss.getStoreChanges()));
    }
    
    /** Reads what {@link #writeSnapshot} writes, in the same order. */
    private BProgramSyncSnapshot readSnapshot(BPJSStubInputStream in) throws IOException, ClassNotFoundException {
        Header header = (Header) in.readObject();

        Map<String, Object> dataStore = (Map<String, Object>) in.readObject();

        Set<BThreadSyncSnapshot> bthreads = new HashSet<>(header.bthreadCount);
        for (int i = 0; i < header.bthreadCount; i++) {
            bthreads.add(readBThreadSnapshot(in, dataStore));
        }

        List<BEvent> externalEvents = new ArrayList<>(header.externalEventCount);
        for (int i = 0; i < header.externalEventCount; i++) {
            externalEvents.add((BEvent) in.readObject());
        }

        StorageConsolidationResult changes = fromSavedForm(in.readObject(), bthreads, dataStore);
        return new BProgramSyncSnapshot(bprogram, bthreads, dataStore, externalEvents, header.fa, changes);
    }

    /** Saved form of {@link StorageConsolidationResult#ALREADY_APPLIED}. */
    private static final String CHANGES_APPLIED = "applied";

    /** @return the modification of each key, or a list of {b-thread name, modification} if they conflict. */
    private static Object toSavedForm(StorageConsolidationResult changes) {
        if ( changes == StorageConsolidationResult.ALREADY_APPLIED ) return CHANGES_APPLIED;
        Map<String, Object> saved = new TreeMap<>(); // fixed order, as above
        if ( changes instanceof Conflict ) {
            ((Conflict) changes).conflicts.forEach( (key, mods) -> {
                List<Object[]> list = new ArrayList<>();
                mods.forEach( (bt, mod) -> list.add(new Object[]{bt.getName(), mod}) );
                list.sort( Comparator.comparing(pair -> (String) pair[0]) );
                saved.put(key, list);
            });
        } else {
            saved.putAll( ((Success) changes).getUpdates() );
        }
        return saved.isEmpty() ? null : saved;
    }

    /**
     * Rebuilds the store changes saved by {@link #toSavedForm}.
     *
     * @param saved     the saved form, or {@code null} if there were no changes
     * @param bthreads  the b-threads of the snapshot, used for finding those that conflict by name
     * @param dataStore the store of the snapshot
     * @return the changes, or the conflict between them
     */
    private static StorageConsolidationResult fromSavedForm(Object saved, Set<BThreadSyncSnapshot> bthreads, Map<String, Object> dataStore) {
        if ( CHANGES_APPLIED.equals(saved) ) return StorageConsolidationResult.ALREADY_APPLIED;
        Map<String, MapProxy.Modification<Object>> updates = new HashMap<>();
        Map<String, Map<BThreadSyncSnapshot, MapProxy.Modification<Object>>> conflicts = new HashMap<>();
        if ( saved != null ) {
            ((Map<String, Object>) saved).forEach( (key, value) -> {
                if ( value instanceof List ) {
                    Map<BThreadSyncSnapshot, MapProxy.Modification<Object>> mods = new HashMap<>();
                    for ( Object[] pair : (List<Object[]>) value ) {
                        // b-threads that are done are not part of the snapshot
                        BThreadSyncSnapshot bthread = bthreads.stream().filter( bt -> bt.getName().equals(pair[0]) ).findAny()
                            .orElseGet( () -> new BThreadSyncSnapshot((String) pair[0], null, null, null, null, null, new MapProxy<>(dataStore)) );
                        mods.put(bthread, (MapProxy.Modification<Object>) pair[1]);
                    }
                    conflicts.put(key, mods);
                } else {
                    updates.put(key, (MapProxy.Modification<Object>) value);
                }
            });
        }
        return conflicts.isEmpty() ? new Success(updates) : new Conflict(conflicts);
    }
    
    private void writeBThreadSnapshot(BThreadSyncSnapshot bss, BPJSStubOutputStream outs) throws IOException {
        try {
            outs.writeObject(bss.getName());
            outs.writeObject(bss.getEntryPoint());
            outs.writeObject(bss.getInterrupt().orElse(null));
            outs.writeObject(bss.getSyncStatement());
            outs.writeObject(bss.getData());
            outs.writeObject(bss.getStorageModifications());
            outs.writeObject(bss.getContinuation());
        } catch ( IOException iox ) {
            throw new IOException("While serializing b-thread '" + bss.getName() + "': " + iox.getMessage(), iox.getCause());
        }
    }

    private BThreadSyncSnapshot readBThreadSnapshot(BPJSStubInputStream sis, Map<String,Object> bprogramDataStore) throws IOException, ClassNotFoundException {
        String name = (String) sis.readObject();
        Function entryPoint = (Function) sis.readObject();
        Function interruptHandler = (Function) sis.readObject();
        SyncStatement stmt = (SyncStatement) sis.readObject();
        Object data = sis.readObject();
        Object modifications = sis.readObject();
        Object cont = sis.readObject();

        MapProxy proxy = new MapProxy(bprogramDataStore, (Map<String, MapProxy.Modification<Object>>) modifications);
        final BThreadSyncSnapshot bThreadSyncSnapshot = new BThreadSyncSnapshot(name, entryPoint, interruptHandler, cont, stmt, data, proxy);

        return bThreadSyncSnapshot;
    }
    
}
