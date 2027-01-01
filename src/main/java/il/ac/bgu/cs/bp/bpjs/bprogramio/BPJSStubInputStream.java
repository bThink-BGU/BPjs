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
package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.internal.ScriptableUtils;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Set;
import org.mozilla.javascript.NativeMap;
import org.mozilla.javascript.NativeSet;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.serialize.ScriptableInputStream;

/**
 * Reads and de-serializes object input streams with {@link StreamObjectStub}s.
 * 
 * @author michael
 */
public class BPJSStubInputStream extends ScriptableInputStream {

    private final HashMap<String, SerializationStubber> stubbers = new HashMap<>();

    public BPJSStubInputStream(InputStream in, Set<SerializationStubber> someStubbers) throws IOException {
        super(in, BPjs.getBPjsScope());
        for ( var stb : someStubbers ) {
            stubbers.put(stb.getId(), stb);
        }
    }

    @Override
    protected Object resolveObject(Object obj) throws IOException {
        if ( obj instanceof StreamObjectStub ) {
            return stubbers.get(((StreamObjectStub)obj).getStubberId()).objectFor((StreamObjectStub) obj);
        }
        if ( obj instanceof BuiltInFunctions.Reference ) {
            return ((BuiltInFunctions.Reference) obj).resolve();
        }
        if ( obj instanceof NativeSet || obj instanceof NativeMap ) {
            ScriptableUtils.rehash((ScriptableObject) obj);
        } else if ( ScriptableUtils.isStringObject(obj) ) {
            ScriptableUtils.restoreLength((ScriptableObject) obj);
        }
        return super.resolveObject(obj);
    }

    @Override
    protected Object readObjectOverride() throws IOException, ClassNotFoundException {
        return super.readObjectOverride();
    }
    
}
