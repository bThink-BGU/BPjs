package il.ac.bgu.cs.bp.bpjs.execution;

import il.ac.bgu.cs.bp.bpjs.model.StringBProgram;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.assertEquals;

import il.ac.bgu.cs.bp.bpjs.analysis.DfsBProgramVerifier;
import il.ac.bgu.cs.bp.bpjs.analysis.VerificationResult;
import il.ac.bgu.cs.bp.bpjs.model.BEvent;
import il.ac.bgu.cs.bp.bpjs.model.ResourceBProgram;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.InMemoryEventLoggingListener;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.PrintBProgramRunnerListener;
import il.ac.bgu.cs.bp.bpjs.analysis.eventpattern.EventPattern;
import il.ac.bgu.cs.bp.bpjs.execution.listeners.BProgramRunnerListenerAdapter;
import il.ac.bgu.cs.bp.bpjs.model.BProgram;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/**
 * @author @michbarsinai
 */
public class InterruptHandlerTest {

    @Test
    public void echoEventTest() throws InterruptedException {
        BProgramRunner sut = new BProgramRunner(new ResourceBProgram("InterruptHandler.js") );
        sut.addListener(new PrintBProgramRunnerListener() );
        InMemoryEventLoggingListener eventLogger = sut.addListener( new InMemoryEventLoggingListener() );
        
        sut.run();
        
        eventLogger.getEvents().forEach(e->System.out.println(e) );
        EventPattern expected = new EventPattern()
                .append(new BEvent("boom"))
                .append(new BEvent("boom"))
                .append(new BEvent("internalValue"));
        
        assertTrue( expected.matches(eventLogger.getEvents()) );
    }
    
    @Test
    public void illegalBsyncTest() throws InterruptedException {
        BProgramRunner sut = new BProgramRunner(new ResourceBProgram("InterruptHandler_illegal.js") );

        final AtomicBoolean errorCalled = new AtomicBoolean();
        final AtomicBoolean errorMadeSense = new AtomicBoolean();
        
        sut.addListener( new BProgramRunnerListenerAdapter() {
            @Override
            public void error(BProgram bp, Exception ex) {
                errorCalled.set(true);
                System.out.println(ex.getMessage());
                errorMadeSense.set(ex.getMessage().contains("bp.sync"));
            }
        });

        sut.run();
        
        assertTrue( errorCalled.get() );
        assertTrue( errorMadeSense.get() );
    }
    
    /** A handler is not a b-thread, so it cannot set an interrupt handler. */
    @Test
    public void setInterruptHandlerInAHandlerIsAnError() throws InterruptedException {
        BProgramRunner sut = new BProgramRunner(new StringBProgram(
            "bp.registerBThread('interrupted', function () {" +
            "  bp.setInterruptHandler(function (evt) { bp.setInterruptHandler(function () {}); });" +
            "  bp.sync({interrupt: bp.Event('boom')});" +
            "});" +
            "bp.registerBThread('requester', function () { bp.sync({request: bp.Event('boom')}); });"));
        List<String> errors = new ArrayList<>();
        sut.addListener( new BProgramRunnerListenerAdapter() {
            @Override
            public void error(BProgram bp, Exception ex) {
                errors.add(ex.getMessage());
            }
        });

        sut.run();

        assertEquals( 1, errors.size() );
        assertTrue( errors.get(0).contains("bp.setInterruptHandler") );
    }
    @Test
    public void illegalBsyncVerificationTest() throws InterruptedException {
        BProgram sut = new ResourceBProgram("InterruptHandler_illegal.js");

        var vfr = new DfsBProgramVerifier();
        
        try {
            VerificationResult res = vfr.verify(sut);
            assertTrue( res.isViolationFound() );
            System.out.println(
                "found violation: " + 
                res.getViolation().get().describe()
            );
            
        } catch (Exception e) {
            e.printStackTrace(System.out);
        }
        
    }

}