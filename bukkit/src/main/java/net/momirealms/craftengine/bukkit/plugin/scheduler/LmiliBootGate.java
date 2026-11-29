package net.momirealms.craftengine.bukkit.plugin.scheduler;

import fun.bm.mili.api.Mili;
import net.momirealms.craftengine.core.util.VersionHelper;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * LMili 启动时序门闩：RegionTickPool 晚于插件 onEnable 初始化，期间 {@code Mili.isSupported()} 为 false，
 * 依赖异步任务完成的启用流程若在该窗口执行并同步 join，会与服务端 tick 循环互相等待而死锁。
 *
 * <p>门闩把这类启用动作推迟到调度器就绪后再执行。自重排走遗留 {@code Bukkit.getScheduler().runTaskLater}：
 * 该路径在桥接未就绪时会把任务投到全局 tick 线程，就绪后由 PluginSchedulerBridge 的真实延迟队列驱动；
 * 启动窗口内 {@code GlobalRegionScheduler.runDelayed} 会落入 NoopScheduler 被静默丢弃，故不可用于自重排。</p>
 */
public final class LmiliBootGate {

    private static final long FIRST_RECHECK_DELAY_TICKS = 1L;
    private static final long RECHECK_DELAY_TICKS = 5L;
    private static final int MAX_ATTEMPTS = 600;

    private final Plugin plugin;
    private final AtomicBoolean done = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicReference<BukkitTask> pending = new AtomicReference<>();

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
        this.schedule(action, 0);
    }

    public void cancel() {
        this.cancelled.set(true);
        BukkitTask task = this.pending.getAndSet(null);
        if (task != null) {
            task.cancel();
        }
    }

    private void schedule(Runnable action, int attempt) {
        if (this.cancelled.get() || this.done.get()) {
            return;
        }
        if (attempt > MAX_ATTEMPTS) {
            this.plugin.getLogger().severe("LMili scheduler did not become ready in time, running CraftEngine enable synchronously as a fallback.");
            if (this.done.compareAndSet(false, true)) {
                action.run();
            }
            return;
        }
        long delayTicks = (attempt == 0) ? FIRST_RECHECK_DELAY_TICKS : RECHECK_DELAY_TICKS;
        BukkitTask task = Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            this.pending.set(null);
            if (this.cancelled.get() || this.done.get()) {
                return;
            }
            if (!Mili.isSupported()) {
                this.schedule(action, attempt + 1);
                return;
            }
            if (this.done.compareAndSet(false, true)) {
                this.plugin.getLogger().info("LMili scheduler is ready, CraftEngine enable continues.");
                action.run();
            }
        }, delayTicks);
        this.pending.set(task);
    }
}
