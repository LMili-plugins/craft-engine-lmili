package net.momirealms.craftengine.bukkit.plugin.scheduler;

import fun.bm.mili.api.Mili;
import net.momirealms.craftengine.core.util.VersionHelper;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * LMili 启动时序门闩：RegionTickPool 晚于插件 onEnable 初始化，期间 {@code Mili.isSupported()} 为 false，
 * 依赖异步任务完成的启用流程若在该窗口执行并同步 join，会与服务端 tick 循环互相等待而死锁。
 *
 * <p>门闩把这类启用动作推迟到调度器就绪后再执行。等待本身放在 JVM 公共池的一次性任务里轮询
 * {@code Mili.isSupported()}，不用遗留调度器自重排：桥接未就绪时会把任何自重排任务内联到提交栈，
 * 既无真实延迟也会在启动窗口耗尽重试预算。就绪（或超时兜底）后经遗留 {@code runTask} 把动作交回全局 tick 线程。</p>
 */
public final class LmiliBootGate {

    private static final long POLL_INTERVAL_MILLIS = 25L;
    private static final long TIMEOUT_MILLIS = 60_000L;

    private final Plugin plugin;
    private final AtomicBoolean done = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public LmiliBootGate(Plugin plugin) {
        this.plugin = plugin;
    }

    public boolean shouldDefer() {
        if (!VersionHelper.hasLmiliPatch) {
            return false;
        }
        return !Mili.isSupported();
    }

    public void runOrDefer(Runnable action) {
        if (this.cancelled.get()) {
            return;
        }
        if (!this.shouldDefer()) {
            if (this.done.compareAndSet(false, true)) {
                action.run();
            }
            return;
        }
        this.plugin.getLogger().info("LMili scheduler is not ready, CraftEngine enable is deferred until RegionTickPool is up.");
        CompletableFuture.runAsync(() -> awaitAndRun(action));
    }

    public void cancel() {
        this.cancelled.set(true);
    }

    private void awaitAndRun(Runnable action) {
        long deadlineNanos = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000L;
        while (!this.cancelled.get() && !this.done.get()) {
            if (Mili.isSupported()) {
                submit(action, true);
                return;
            }
            if (System.nanoTime() >= deadlineNanos) {
                this.plugin.getLogger().severe("LMili scheduler did not become ready in time, running CraftEngine enable synchronously as a fallback.");
                submit(action, false);
                return;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void submit(Runnable action, boolean announce) {
        Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (this.cancelled.get() || this.done.get()) {
                return;
            }
            if (this.done.compareAndSet(false, true)) {
                if (announce) {
                    this.plugin.getLogger().info("LMili scheduler is ready, CraftEngine enable continues.");
                }
                try {
                    action.run();
                } catch (Throwable t) {
                    this.plugin.getLogger().log(Level.WARNING, "CraftEngine enable failed", t);
                }
            }
        });
    }
}
