package net.momirealms.craftengine.core.world.chunk.storage;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import net.momirealms.craftengine.core.plugin.CraftEngine;
import net.momirealms.craftengine.core.plugin.scheduler.BackgroundTasks;
import net.momirealms.craftengine.core.plugin.scheduler.DummyTask;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Ported from Luminol <a href="https://github.com/LuminolMC/Luminol">...</a>
 * The implementation follows the upstream code as closely as possible. Deliberate divergences,
 * limited to CraftEngine adaptations:
 */
public final class LinearRegionFileFlusher implements Runnable {
    private static final class Holder {
        private static final LinearRegionFileFlusher INSTANCE = new LinearRegionFileFlusher(
                1000L,
                5000L
        );
    }

    public static LinearRegionFileFlusher shared() {
        return Holder.INSTANCE;
    }

    private final Set<BufferedLinearRegionFile> inManagement = new ObjectArraySet<>();
    private final SchedulerTask flusherChecker;
    private final Executor ioWorkerPool;
    private final long flushOfWriteTimeoutMs;

    public LinearRegionFileFlusher(long checkIntervalMs, long flushOfWriteTimeoutMs) {
        if (checkIntervalMs <= 0) throw new IllegalArgumentException("Check interval must > 0");
        if (flushOfWriteTimeoutMs <= 0) throw new IllegalArgumentException("Flush of write timeout must > 0");

        BackgroundTasks tasks = backgroundTasks();
        this.ioWorkerPool = tasks == null ? Runnable::run : tasks.executor();
        this.flusherChecker = tasks == null
                ? new DummyTask()
                : tasks.scheduleWithFixedDelay(this, checkIntervalMs, checkIntervalMs);
        this.flushOfWriteTimeoutMs = flushOfWriteTimeoutMs;
    }

    private static BackgroundTasks backgroundTasks() {
        CraftEngine engine = CraftEngine.instanceIfPresent();
        return engine == null ? null : engine.backgroundTasks();
    }

    public void shutdown() {
        this.flusherChecker.cancel();
    }

    @Override
    public void run() {
        final long currentNanos = System.nanoTime();
        final BufferedLinearRegionFile[] copied;

        synchronized (this) {
            copied = this.inManagement.toArray(new BufferedLinearRegionFile[0]);
        }

        final List<BufferedLinearRegionFile> toRemove = new ObjectArrayList<>();
        for (BufferedLinearRegionFile file : copied) {
            // try acquiring the read lock
            if (!file.softReadLock()) {
                // if the read lock is unacquirable, it might mean there is another operation processing(might be a writing operation)
                continue;
            }

            boolean closed;

            try {
                // check if the file is closed
                closed = file.isClosedRaw();
            } finally {
                file.releaseReadLock();
            }

            if (closed) {
                // add to pending remove list so that we could clean the closed file correctly
                toRemove.add(file);
                continue;
            }

            // skip non sync-required files
            if (!file.shouldSync()) {
                continue;
            }

            final long lastWriteNanos = file.getLastWritten();
            final long timeElapsed = (currentNanos - lastWriteNanos) / 1_000_000; // Convert to milliseconds

            // if deadline(timeout) reached
            if (timeElapsed >= this.flushOfWriteTimeoutMs) {
                // already marked to flush
                if (!file.markAsBeingSynced()) {
                    continue;
                }

                this.ioWorkerPool.execute(() -> {
                    try {
                        file.syncIfNeeded();
                    } catch (IOException e) {
                        CraftEngine.instance().logger().warn("Failed to sync master file: ", e);
                    }
                });
            }
        }

        synchronized (this) {
            // clean closed files
            for (BufferedLinearRegionFile file : toRemove) {
                this.inManagement.remove(file);
            }
        }
    }

    public void removeFile(BufferedLinearRegionFile fileToRemove) {
        synchronized (this) {
            this.inManagement.remove(fileToRemove);
        }
    }

    public void addFile(BufferedLinearRegionFile fileToAdd) {
        synchronized (this) {
            this.inManagement.add(fileToAdd);
        }
    }
}
