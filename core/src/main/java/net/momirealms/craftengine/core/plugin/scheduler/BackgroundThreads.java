package net.momirealms.craftengine.core.plugin.scheduler;

import net.momirealms.craftengine.core.plugin.CraftEngine;

import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * core 层访问 {@link BackgroundTasks} 的统一入口。
 *
 * <p>插件实例尚未建立或抽象未注入时退化为「同步执行」：不创建任何线程，
 * 保证单测与非插件环境下 IO 路径仍然可用。</p>
 */
public final class BackgroundThreads {

    private BackgroundThreads() {}

    public static Executor executor() {
        BackgroundTasks tasks = tasks();
        return tasks == null ? Runnable::run : tasks.executor();
    }

    public static SchedulerTask fixedDelay(Runnable task, long delayMillis, long periodMillis) {
        BackgroundTasks tasks = tasks();
        if (tasks == null) {
            return new DummyTask();
        }
        return tasks.scheduleWithFixedDelay(task, delayMillis, periodMillis);
    }

    public static SchedulerTask delayed(Runnable task, long delay, TimeUnit unit) {
        BackgroundTasks tasks = tasks();
        if (tasks == null) {
            task.run();
            return new DummyTask();
        }
        return tasks.delayed(task, delay, unit);
    }

    public static void shutdown() {
        BackgroundTasks tasks = tasks();
        if (tasks != null) tasks.shutdown();
    }

    private static BackgroundTasks tasks() {
        CraftEngine engine = CraftEngine.instanceIfPresent();
        return engine == null ? null : engine.backgroundTasks();
    }
}
