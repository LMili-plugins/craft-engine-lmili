package net.momirealms.craftengine.bukkit.plugin.scheduler;

import fun.bm.mili.api.CancellableTask;
import fun.bm.mili.api.Mili;
import fun.bm.mili.api.Scheduler;
import net.momirealms.craftengine.bukkit.plugin.BukkitCraftEngine;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.MiliExecutor;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.MiliRepeatingTask;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.MiliTask;
import net.momirealms.craftengine.core.plugin.scheduler.PlatformExecutor;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerAdapter;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;
import org.bukkit.Bukkit;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * LMili 版调度适配：不创建任何 Java 线程，异步/延迟/周期任务全部交给 MiliScheduler。
 *
 * <p>core 层只依赖 {@link SchedulerAdapter#async()} 返回的 {@link Executor}，
 * 因此把该 Executor 实现为「提交即走 Mili 异步 worker」后，
 * {@code CompletableFuture.runAsync(task, executor)} 之类的既有编排无需改动即可落到 LMili 设施上。</p>
 */
public final class MiliSchedulerAdapter implements SchedulerAdapter {

    private static final int TRACK_THRESHOLD = 512;
    private static final long TICK_MILLIS = 50L;

    private final BukkitCraftEngine plugin;
    private final MiliExecutor platform;
    private final Set<CancellableTask> tracked = new CopyOnWriteArraySet<>();
    private final AtomicBoolean degradedWarned = new AtomicBoolean(false);

    public MiliSchedulerAdapter(BukkitCraftEngine plugin) {
        this.plugin = plugin;
        this.platform = new MiliExecutor(plugin);
    }

    @Override
    public Executor async() {
        return this::asyncExecute;
    }

    @Override
    public PlatformExecutor platform() {
        return this.platform;
    }

    @Override
    public SchedulerTask asyncLater(Runnable task, long delay, TimeUnit unit) {
        Scheduler scheduler = mili();
        if (scheduler == null) {
            // 启动窗口内调度器未就绪：交给遗留 Bukkit 桥接（不阻塞调用线程，不会与 tick 循环互相等待）
            this.warnNotReady("asyncLater");
            long delayTicks = Math.max(1L, unit.toMillis(Math.max(0L, delay)) / TICK_MILLIS);
            return MiliTask.of(Bukkit.getScheduler().runTaskLater(this.plugin.javaPlugin(), task, delayTicks));
        }
        CancellableTask handle = scheduler.runDelayedCancellable(task, Math.max(0L, delay), unit);
        this.track(handle);
        return MiliTask.of(handle);
    }

    @Override
    public SchedulerTask asyncRepeating(Runnable task, long delay, long interval, TimeUnit unit) {
        if (mili() == null) {
            return this.repeatingViaBridge(task, delay, interval, unit);
        }
        MiliRepeatingTask handle = new MiliRepeatingTask();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                task.run();
            } catch (Throwable t) {
                this.plugin.logger().warn("CraftEngine repeating task failed: " + t.getMessage());
            }
            if (handle.stopped()) {
                return;
            }
            handle.setCurrent(this.asyncLater(step[0], interval, unit));
        };
        handle.setCurrent(this.asyncLater(step[0], delay, unit));
        return handle;
    }

    @Override
    public SchedulerTask asyncRepeating(Consumer<SchedulerTask> task, long delay, long interval, TimeUnit unit) {
        if (mili() == null) {
            return this.repeatingViaBridgeConsumer(task, delay, interval, unit);
        }
        MiliRepeatingTask handle = new MiliRepeatingTask();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                task.accept(handle);
            } catch (Throwable t) {
                this.plugin.logger().warn("CraftEngine repeating task failed: " + t.getMessage());
            }
            if (handle.stopped()) {
                return;
            }
            handle.setCurrent(this.asyncLater(step[0], interval, unit));
        };
        handle.setCurrent(this.asyncLater(step[0], delay, unit));
        return handle;
    }

    @Override
    public void shutdownScheduler() {
        this.cancelAll();
    }

    @Override
    public void shutdownExecutor() {
        this.cancelAll();
    }

    // ------------------------------------------------------------- internals

    private void asyncExecute(Runnable task) {
        Scheduler scheduler = mili();
        if (scheduler == null) {
            // 启动窗口内同步执行：Executor 语义下安全，且避免任务丢失或与 tick 循环互相等待
            this.warnNotReady("async");
            task.run();
            return;
        }
        this.track(scheduler.runAsyncCancellable(task));
    }

    private SchedulerTask repeatingViaBridge(Runnable task, long delay, long interval, TimeUnit unit) {
        this.warnNotReady("asyncRepeating");
        long delayTicks = Math.max(1L, unit.toMillis(Math.max(0L, delay)) / TICK_MILLIS);
        long periodTicks = Math.max(1L, unit.toMillis(Math.max(1L, interval)) / TICK_MILLIS);
        MiliRepeatingTask handle = new MiliRepeatingTask();
        handle.setCurrent(MiliTask.of(Bukkit.getScheduler().runTaskTimer(this.plugin.javaPlugin(), () -> {
            try {
                task.run();
            } catch (Throwable t) {
                this.plugin.logger().warn("CraftEngine repeating task failed: " + t.getMessage());
            }
        }, delayTicks, periodTicks)));
        return handle;
    }

    private SchedulerTask repeatingViaBridgeConsumer(Consumer<SchedulerTask> task, long delay, long interval, TimeUnit unit) {
        this.warnNotReady("asyncRepeating");
        long delayTicks = Math.max(1L, unit.toMillis(Math.max(0L, delay)) / TICK_MILLIS);
        long periodTicks = Math.max(1L, unit.toMillis(Math.max(1L, interval)) / TICK_MILLIS);
        MiliRepeatingTask handle = new MiliRepeatingTask();
        handle.setCurrent(MiliTask.of(Bukkit.getScheduler().runTaskTimer(this.plugin.javaPlugin(), () -> {
            try {
                task.accept(handle);
            } catch (Throwable t) {
                this.plugin.logger().warn("CraftEngine repeating task failed: " + t.getMessage());
            }
        }, delayTicks, periodTicks)));
        return handle;
    }

    private void track(CancellableTask handle) {
        if (handle == null || handle == CancellableTask.NONE) {
            return;
        }
        this.tracked.add(handle);
        if (this.tracked.size() >= TRACK_THRESHOLD) {
            this.tracked.removeIf(CancellableTask::isDone);
        }
    }

    private void cancelAll() {
        for (CancellableTask handle : this.tracked) {
            try {
                handle.cancel();
            } catch (RuntimeException ignored) {
                // 句柄已终结或服务端正在关闭，取消失败可忽略
            }
        }
        this.tracked.clear();
    }

    private Scheduler mili() {
        try {
            return Mili.isSupported() ? Mili.scheduler() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void warnNotReady(String kind) {
        if (this.degradedWarned.compareAndSet(false, true)) {
            this.plugin.logger().warn("LMili scheduler is not ready, " + kind
                    + " tasks are handled by the legacy Bukkit scheduler bridge until it becomes ready.");
        }
    }
}
