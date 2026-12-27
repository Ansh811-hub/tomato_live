package com.tomato.tomato_live.worker;

import com.tomato.tomato_live.dispatch.DispatchProperties;
import com.tomato.tomato_live.service.DispatchWorkerService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class DispatchWorkerRunnerTest {

    @Test
    void normalShutdownWakesIdlePollImmediatelyWithoutWaitingFullInterval() throws Exception {
        DispatchWorkerService workerService = mock(DispatchWorkerService.class);
        CountDownLatch cycleDone = new CountDownLatch(1);
        doAnswer(inv -> {
            cycleDone.countDown();
            return new DispatchWorkerService.DispatchCycleResult(0, 0, 0);
        }).when(workerService).runOnce(any());

        DispatchProperties props = new DispatchProperties();
        props.getWorker().setEnabled(true);
        props.getWorker().setPollIntervalMs(30_000L);

        DispatchWorkerRunner runner = new DispatchWorkerRunner(workerService, props, 5_000L);
        runner.run(new DefaultApplicationArguments());
        assertTrue(cycleDone.await(5, TimeUnit.SECONDS));
        assertTrue(runner.isRunning());

        long startNs = System.nanoTime();
        runner.destroy();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

        assertFalse(runner.isRunning());
        assertTrue(elapsedMs < 2_000L, "Expected prompt shutdown without waiting 30s poll interval, took " + elapsedMs + "ms");
        verify(workerService, times(1)).runOnce(any());
    }

    @Test
    void shutdownDuringProcessingWaitsForActiveCycleWithoutInterruptingItAndStopsNextSteps() throws Exception {
        DispatchWorkerService workerService = mock(DispatchWorkerService.class);
        CountDownLatch inCycle = new CountDownLatch(1);
        CountDownLatch allowCycleFinish = new CountDownLatch(1);
        AtomicBoolean wasInterrupted = new AtomicBoolean(false);
        AtomicBoolean shouldContinueAfterStop = new AtomicBoolean(true);
        AtomicInteger cycles = new AtomicInteger(0);

        doAnswer(inv -> {
            cycles.incrementAndGet();
            BooleanSupplier shouldContinue = inv.getArgument(0);
            inCycle.countDown();
            assertTrue(allowCycleFinish.await(5, TimeUnit.SECONDS));
            wasInterrupted.set(Thread.currentThread().isInterrupted());
            shouldContinueAfterStop.set(shouldContinue.getAsBoolean());
            return new DispatchWorkerService.DispatchCycleResult(0, 1, 0);
        }).when(workerService).runOnce(any());

        DispatchProperties props = new DispatchProperties();
        props.getWorker().setEnabled(true);
        props.getWorker().setPollIntervalMs(50L);

        DispatchWorkerRunner runner = new DispatchWorkerRunner(workerService, props, 5_000L);
        runner.run(new DefaultApplicationArguments());
        assertTrue(inCycle.await(5, TimeUnit.SECONDS));

        AtomicBoolean stopReturned = new AtomicBoolean(false);
        Thread stopper = new Thread(() -> {
            runner.stop();
            stopReturned.set(true);
        });
        stopper.start();

        // Give stop() a moment to set stopping=true; worker must wait cleanly, NOT interrupt active cycle.
        Thread.sleep(100L);
        assertFalse(stopReturned.get(), "stop() must wait for active in-flight cycle to finish");

        allowCycleFinish.countDown();
        stopper.join(5_000L);

        assertTrue(stopReturned.get());
        assertFalse(wasInterrupted.get(), "Active processing cycle must NOT be interrupted during graceful shutdown");
        assertFalse(shouldContinueAfterStop.get(), "shouldContinue must become false once shutdown begins");
        assertFalse(runner.isRunning());
        assertEquals(1, cycles.get(), "No new cycle may start after shutdown begins");
    }

    @Test
    void interruptedPollingStopsCleanly() throws Exception {
        DispatchWorkerService workerService = mock(DispatchWorkerService.class);
        CountDownLatch cycleDone = new CountDownLatch(1);
        doAnswer(inv -> {
            cycleDone.countDown();
            return new DispatchWorkerService.DispatchCycleResult(0, 0, 0);
        }).when(workerService).runOnce(any());

        DispatchProperties props = new DispatchProperties();
        props.getWorker().setEnabled(true);
        props.getWorker().setPollIntervalMs(30_000L);

        DispatchWorkerRunner runner = new DispatchWorkerRunner(workerService, props, 5_000L);
        runner.run(new DefaultApplicationArguments());
        assertTrue(cycleDone.await(5, TimeUnit.SECONDS));

        // Interrupt the polling thread directly to verify InterruptedException handling.
        Thread workerThread = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> "dispatch-worker-loop".equals(t.getName()))
                .findFirst()
                .orElseThrow();
        workerThread.interrupt();
        workerThread.join(2_000L);
        assertFalse(workerThread.isAlive());
        assertFalse(runner.isRunning());
        runner.destroy();
    }
}
