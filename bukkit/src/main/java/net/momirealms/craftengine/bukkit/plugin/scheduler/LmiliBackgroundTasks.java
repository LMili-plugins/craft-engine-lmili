package net.momirealms.craftengine.bukkit.plugin.scheduler;

import net.momirealms.craftengine.core.plugin.scheduler.BackgroundTasks;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerAdapter;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;

import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * 把 core 的后台任务出口接到 {@link SchedulerAdapter} 上。
 *
 * <p>LMili 下 {@code executor()} 提交即进入 Mili 异步 worker；固定延迟周期任务由
 * 适配层的自重排链实现（上一轮结束后才排下一轮），不创建任何 Java 线程。</p>
 */
public final class LmiliBackgroundTasks implements BackgroundTasks {

    private final SchedulerAdapter delegate;

    public LmiliBackgroundTasks(SchedulerAdapter delegate) {
        this.delegate = delegate;
    }

    @Override
    public Executor executor() {
        return this.delegate.async();
    }

    @Override
    public SchedulerTask delayed(Runnable task, long delay, TimeUnit unit) {
        return this.delegate.asyncLater(task, delay, unit);
    }

    @Override
    public SchedulerTask scheduleWithFixedDelay(Runnable task, long delayMillis, long periodMillis) {
        return this.delegate.asyncRepeating(task, Math.max(0L, delayMillis), Math.max(1L, periodMillis), TimeUnit.MILLISECONDS);
    }

    @Override
    public void shutdown() {
        this.delegate.shutdownScheduler();
    }
}
