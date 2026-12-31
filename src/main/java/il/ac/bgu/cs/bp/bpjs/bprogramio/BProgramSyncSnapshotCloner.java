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

import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import java.io.IOException;

/**
 * Clones a {@link BProgramSyncSnapshot}.
 * 
 * @author michael
 */
public class BProgramSyncSnapshotCloner {

	public static BProgramSyncSnapshot clone(BProgramSyncSnapshot src) {
		return new BProgramSyncSnapshotCloner(src).copy();
	}

	private final BProgramIO io;
	private final byte[] serialized;

	/**
	 * Prepares for making several copies of {@code src}, which is serialized only once.
	 *
	 * @param src the snapshot to copy
	 */
	public BProgramSyncSnapshotCloner(BProgramSyncSnapshot src) {
		io = BProgramIO.forCopying(src.getBProgram());
		try {
			serialized = io.serialize(src);
		} catch (IOException ex) {
			throw new RuntimeException("Failed to clone snapshot: " + ex.getMessage(), ex);
		}
	}

	/** @return a new copy of the snapshot. */
	public BProgramSyncSnapshot copy() {
		try {
			return io.deserialize(serialized);
		} catch (IOException | ClassNotFoundException ex) {
			throw new RuntimeException("Failed to clone snapshot: " + ex.getMessage(), ex);
		}
	}
}
