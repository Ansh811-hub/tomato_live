package com.tomato.tomato_live.worker;

import com.tomato.tomato_live.dispatch.DispatchProperties;
import com.tomato.tomato_live.service.DispatchWorkerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opt-in polling loop active ONLY when dispatch.worker.enabled=true (for the
 * independent worker process / Vercel Daemon). Never active in the API process.
 *
 * Uses a dedicated worker thread with a CountDownLatch wait so SIGTERM/shutdown
 * wakes an idle poll immediately WITHOUT interrupting an active database transaction,
 * and waits for the current cycle to finish cleanly before Spring closes DataSource/Redis.
 */
@Component
@ConditionalOnProperty(name = "dispatch.worker.enabled", havingValue = "true")
public class DispatchWorkerRunner implements ApplicationRunner, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorkerRunner.class);
    static final long DEFAULT_SHUTDOWN_TIMEOUT_MS = 10_000L;

    private final DispatchWorkerService workerService;
    private final DispatchProperties properties;
    private final long shutdownTimeoutMs;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private final CountDownLatch shutdownLatch = new CountDownLatch(1);
    private volatile Thread workerThread;

    @Autowired
    public DispatchWorkerRunner(
            DispatchWorkerService workerService,
            DispatchProperties properties) {
        this(workerService, properties, DEFAULT_SHUTDOWN_TIMEOUT_MS);
    }

    DispatchWorkerRunner(
            DispatchWorkerService workerService,
            DispatchProperties properties,
            long shutdownTimeoutMs) {
        this.workerService = workerService;
        this.properties = properties;
        this.shutdownTimeoutMs = shutdownTimeoutMs;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (stopping.get()) {
            running.set(false);
            return;
        }

        long pollIntervalMs = properties.getWorker().getPollIntervalMs();
        Thread thread = new Thread(() -> runLoop(pollIntervalMs), "dispatch-worker-loop");
        thread.setDaemon(false);
        this.workerThread = thread;
        log.info("Starting independent dispatch worker loop with pollIntervalMs={}", pollIntervalMs);
        thread.start();
    }

    private void runLoop(long pollIntervalMs) {
        try {
            while (running.get() && !stopping.get() && !Thread.currentThread().isInterrupted()) {
                try {
                    workerService.runOnce(() -> running.get() && !stopping.get() && !Thread.currentThread().isInterrupted());
                } catch (RuntimeException ex) {
                    log.error("Dispatch worker cycle failed; will retry on next poll interval", ex);
                }

                if (!running.get() || stopping.get() || Thread.currentThread().isInterrupted()) {
                    break;
                }

                try {
                    boolean stopped = shutdownLatch.await(pollIntervalMs, TimeUnit.MILLISECONDS);
                    if (stopped) {
                        break;
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            running.set(false);
            log.info("Dispatch worker loop stopped cleanly");
        }
    }

    @Override
    public void destroy() {
        stop();
    }

    public void stop() {
        if (stopping.compareAndSet(false, true)) {
            log.info("Shutdown requested for dispatch worker loop");
        }
        running.set(false);
        shutdownLatch.countDown();

        Thread thread = this.workerThread;
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(shutdownTimeoutMs);
                if (thread.isAlive()) {
                    log.warn("Dispatch worker loop did not terminate within {} ms; interrupting", shutdownTimeoutMs);
                    thread.interrupt();
                    thread.join(1_000L);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted while waiting for dispatch worker loop shutdown");
            }
        }
    }

    public boolean isRunning() {
        Thread thread = this.workerThread;
        return thread != null && thread.isAlive();
    }
}
