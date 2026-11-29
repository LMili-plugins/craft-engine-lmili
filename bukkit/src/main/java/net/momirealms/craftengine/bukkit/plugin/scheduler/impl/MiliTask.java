package net.momirealms.craftengine.bukkit.plugin.scheduler.impl;

import fun.bm.mili.api.CancellableTask;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;
import org.bukkit.scheduler.BukkitTask;

public final class MiliTask {

    private MiliTask() {
    }

    public static SchedulerTask of(CancellableTask task) {
        if (task == null || task == CancellableTask.NONE) {
            return new DummyTask();
        }
        return new CancellableWrapper(task);
    }

    public static SchedulerTask of(BukkitTask task) {
        if (task == null) {
            return new DummyTask();
        }
        return new BukkitWrapper(task);
    }

    private static final class CancellableWrapper implements SchedulerTask {
        private final CancellableTask task;

        private CancellableWrapper(CancellableTask task) {
            this.task = task;
        }

        @Override
        public void cancel() {
            this.task.cancel();
        }

        @Override
        public boolean cancelled() {
            return this.task.isCancelled();
        }
    }

    private static final class BukkitWrapper implements SchedulerTask {
        private final BukkitTask task;

        private BukkitWrapper(BukkitTask task) {
            this.task = task;
        }

        @Override
        public void cancel() {
            this.task.cancel();
        }

        @Override
        public boolean cancelled() {
            return this.task.isCancelled();
        }
    }

    private static final class DummyTask implements SchedulerTask {
        @Override
        public void cancel() {
        }

        @Override
        public boolean cancelled() {
            return true;
        }
    }
}
