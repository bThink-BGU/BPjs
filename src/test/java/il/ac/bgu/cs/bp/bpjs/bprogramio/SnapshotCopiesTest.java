package il.ac.bgu.cs.bp.bpjs.bprogramio;

import il.ac.bgu.cs.bp.bpjs.BPjs;
import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import il.ac.bgu.cs.bp.bpjs.model.BProgramSyncSnapshot;
import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static il.ac.bgu.cs.bp.bpjs.model.StorageModificationStrategy.PASSTHROUGH;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class SnapshotCopiesTest {

    private ExecutorService exSvc;
    private BProgramSyncSnapshot first;

    @Before
    public void start() throws Exception {
        exSvc = BPjs.getExecutorServiceMaker().borrowWithName("SnapshotCopiesTest");
        BProgram bprog = new StringBProgram(
            "['b', 'a'].forEach(function (n) { bp.registerBThread(n, function () {\n"
          + "  var list = [0]; while (true) { bp.sync({request: bp.Event('x')}); list.push(1); } }); });");
        first = bprog.setup().start(exSvc, PASSTHROUGH);
    }

    @After
    public void stop() {
        BPjs.getExecutorServiceMaker().returnService(exSvc);
    }

    private BProgramSyncSnapshot advance(BProgramSyncSnapshot state) throws Exception {
        return state.triggerEvent(BEvent.named("x"), exSvc, List.of(), PASSTHROUGH);
    }

    @Test
    public void copiesOfTheSameSnapshotAreIndependent() throws Exception {
        SnapshotArchive archive = new SnapshotArchive(first.getBProgram());
        byte[] bytes = archive.serialize(first);
        BProgramSyncSnapshot advanced = advance(archive.deserialize(bytes));
        assertNotEquals(first, advanced);
        assertEquals(first, archive.deserialize(bytes));
        assertEquals(advanced, advance(archive.deserialize(bytes)));
    }

    @Test
    public void archivedSnapshotsAreSmallAndCanBeRestored() throws Exception {
        SnapshotArchive archive = new SnapshotArchive(first.getBProgram());
        byte[] firstBytes = archive.serialize(first);
        SnapshotArchive.Item firstItem = archive.pack(firstBytes);

        BProgramSyncSnapshot second = advance(BProgramSyncSnapshotCloner.clone(first));
        byte[] secondBytes = archive.serialize(second);
        SnapshotArchive.Item secondItem = archive.pack(secondBytes);

        assertTrue(secondItem.size() + " of " + secondBytes.length, secondItem.size() < secondBytes.length / 5);
        assertArrayEquals(firstBytes, archive.unpack(firstItem));
        assertArrayEquals(secondBytes, archive.unpack(secondItem));
        assertEquals(second, archive.deserialize(archive.unpack(secondItem)));
    }
}
