/*
 * The MIT License
 *
 * Copyright 2018 michael.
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
package il.ac.bgu.cs.bp.bpjs.execution.tasks;

import java.util.Optional;
import org.mozilla.javascript.JavaScriptException;
import org.mozilla.javascript.RhinoException;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.WrappedException;
import org.mozilla.javascript.Wrapper;

/**
 * An exception class that signals a failed assertion
 * 
 * @author michael
 */
public class FailedAssertionException extends RuntimeException {
    
    
    public FailedAssertionException(String message) {
        super(message);
    }

    /**
     * Finds the failed assertion that {@code re} carries: one thrown by
     * {@code bp.ASSERT}, or one that JavaScript caught and threw again.
     * @param re an exception thrown by JavaScript code.
     * @return The failed assertion, if {@code re} carries one.
     */
    public static Optional<FailedAssertionException> findIn(RhinoException re) {
        Object thrown = null;
        if ( re instanceof WrappedException ) {
            thrown = ((WrappedException) re).getWrappedException();

        } else if ( re instanceof JavaScriptException ) {
            thrown = ((JavaScriptException) re).getValue();
            if ( thrown instanceof Scriptable && !(thrown instanceof Wrapper) ) {
                // JavaScript catches a Java exception as an Error that holds it.
                thrown = ScriptableObject.getProperty((Scriptable) thrown, "javaException");
            }
            if ( thrown instanceof Wrapper ) {
                thrown = ((Wrapper) thrown).unwrap();
            }
        }
        return (thrown instanceof FailedAssertionException)
            ? Optional.of((FailedAssertionException) thrown) : Optional.empty();
    }

    
}
