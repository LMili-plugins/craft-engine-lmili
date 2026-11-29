package net.momirealms.craftengine.bukkit.plugin.scheduler;

import fun.bm.mili.api.Mili;
import net.momirealms.craftengine.core.util.VersionHelper;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * LMili 启动时序门闩：RegionTickPool 晚于插件 onEnable 初始化，期间 {@code Mili.isSupported()} 为 false，
 * 依赖异步任务完成的启用流程若在该窗口执行并同步 join，会与服务端 tick 循环互相等待而死锁。
 *
 * <p>门闩把这类启用动作推迟到全局区域调度器上自检重试，待调度器就绪后在 tick 线程继续执行；
 * 非 LMili 环境或已就绪时直接同步执行，行为与改造前一致。</p>
 */
public final class LmiliBootGate {

    private static final long RECHECK_DELAY_TICKS = 10L;
    private static final int MAX_ATTEMPTS = 600;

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
        this.schedule(action, 0);
    }

    public void cancel() {
        this.cancelled.set(true);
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
        this.plugin.getServer().getGlobalRegionScheduler().runDelayed(this.plugin, (task) -> {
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
        }, RECHECK_DELAY_TICKS);
    }
}
