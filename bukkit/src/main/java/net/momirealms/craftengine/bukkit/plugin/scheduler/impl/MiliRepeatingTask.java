package net.momirealms.craftengine.bukkit.plugin.scheduler.impl;

import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 「本轮结束后才排下一轮」的周期任务句柄：取消会同时停掉递归链与当前挂起的一轮。
 */
public final class MiliRepeatingTask implements SchedulerTask {

    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final AtomicReference<SchedulerTask> current = new AtomicReference<>();

    @Override
    public void cancel() {
        this.stopped.set(true);
        SchedulerTask task = this.current.get();
        if (task != null) {
            task.cancel();
        }
    }

    @Override
    public boolean cancelled() {
        return this.stopped.get();
    }

    public boolean stopped() {
        return this.stopped.get();
    }

    public void setCurrent(SchedulerTask task) {
        this.current.set(task);
    }
}
