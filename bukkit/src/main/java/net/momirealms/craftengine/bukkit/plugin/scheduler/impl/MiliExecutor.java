package net.momirealms.craftengine.bukkit.plugin.scheduler.impl;

import fun.bm.mili.api.EntityOrphanedException;
import fun.bm.mili.api.Mili;
import fun.bm.mili.api.Scheduler;
import net.momirealms.craftengine.bukkit.plugin.BukkitCraftEngine;
import net.momirealms.craftengine.core.plugin.scheduler.DummyTask;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * LMili 平台执行器：把 CraftEngine 的调度语义映射到 MiliScheduler。
 *
 * <p>线程模型：全局 tick 线程是唯一的全局串行点，区域任务必须落在目标 region 线程，
 * IO 与阻塞操作走异步 worker。延迟统一换算成毫秒交给真实延迟队列，周期任务用
 * 「本轮结束后才排下一轮」的自重排递归链实现，单轮耗时超过周期也不会叠加并发。</p>
 */
public final class MiliExecutor extends AbstractBukkitExecutor {

    private static final long TICK_MILLIS = 50L;

    private final BukkitCraftEngine plugin;
    private final AtomicBoolean degradedWarned = new AtomicBoolean(false);

    public MiliExecutor(BukkitCraftEngine plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(@NotNull Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
            return;
        }
        // 遗留 CraftScheduler 在 LMili 上由 BukkitSchedulerBridge 转投全局 tick 线程
        Bukkit.getScheduler().runTask(this.plugin.javaPlugin(), r);
    }

    @Override
    public void run(Runnable r, World world, int x, int z) {
        this.submitRegion(world, x, z, r);
    }

    @Override
    public void run(Runnable r, Runnable retired, Entity entity) {
        this.submitEntity(entity, r, retired, 0L);
    }

    @Override
    public void runDelayed(Runnable r, World world, int x, int z) {
        this.submitRegion(world, x, z, r);
    }

    @Override
    public void runDelayed(Runnable r, Runnable retired, Entity entity) {
        this.submitEntity(entity, r, retired, 0L);
    }

    @Override
    public SchedulerTask runLater(Runnable r, long delay, World world, int x, int z) {
        if (world == null) {
            return this.runGlobalLater(r, delay);
        }
        return this.runRegionLater(world, x, z, r, delay);
    }

    @Override
    public SchedulerTask runLater(Runnable r, Runnable retired, long delay, Entity entity) {
        this.submitEntity(entity, r, retired, Math.max(0L, delay));
        return new DummyTask();
    }

    @Override
    public SchedulerTask runRepeating(Runnable r, long delay, long period, World world, int x, int z) {
        if (world == null) {
            return this.repeatGlobal(r, delay, period);
        }
        return this.repeatRegion(world, x, z, r, delay, period);
    }

    @Override
    public SchedulerTask runRepeating(Runnable r, Runnable retired, long delay, long period, Entity entity) {
        return this.repeatEntity(entity, r, retired, delay, period);
    }

    @Override
    public SchedulerTask runAsyncLater(Runnable r, long delayTicks) {
        Scheduler scheduler = mili();
        if (scheduler == null) {
            this.fallback("asyncLater", r);
            return new DummyTask();
        }
        return MiliTask.of(scheduler.runDelayedCancellable(r, Math.max(0L, delayTicks) * TICK_MILLIS, TimeUnit.MILLISECONDS));
    }

    @Override
    public SchedulerTask runAsyncRepeating(Runnable r, long delayTicks, long periodTicks) {
        return this.repeatAsync(r, delayTicks, periodTicks);
    }

    // ------------------------------------------------------------- internals

    private void submitRegion(World world, int x, int z, Runnable r) {
        if (world == null) {
            this.execute(r);
            return;
        }
        Scheduler scheduler = mili();
        if (scheduler == null) {
            this.fallback("region", r);
            return;
        }
        scheduler.runAt(regionLocation(world, x, z), ctx -> r.run());
    }

    private SchedulerTask runRegionLater(World world, int x, int z, Runnable r, long delayTicks) {
        Scheduler scheduler = mili();
        if (scheduler == null) {
            this.fallback("regionLater", r);
            return new DummyTask();
        }
        Location location = regionLocation(world, x, z);
        return MiliTask.of(scheduler.runDelayedCancellable(
                () -> this.runAtRegion(location, r),
                Math.max(0L, delayTicks) * TICK_MILLIS,
                TimeUnit.MILLISECONDS
        ));
    }

    private void runAtRegion(Location location, Runnable r) {
        Scheduler scheduler = mili();
        if (scheduler == null) {
            this.fallback("region", r);
            return;
        }
        scheduler.runAt(location, ctx -> r.run());
    }

    private SchedulerTask runGlobalLater(Runnable r, long delayTicks) {
        if (delayTicks <= 0) {
            if (Bukkit.isPrimaryThread()) {
                r.run();
                return new DummyTask();
            }
            return MiliTask.of(Bukkit.getScheduler().runTask(this.plugin.javaPlugin(), r));
        }
        return MiliTask.of(Bukkit.getScheduler().runTaskLater(this.plugin.javaPlugin(), r, delayTicks));
    }

    private void submitEntity(Entity entity, Runnable r, Runnable retired, long delayTicks) {
        if (entity == null || !entity.isValid()) {
            if (retired != null) {
                retired.run();
            } else {
                this.execute(r);
            }
            return;
        }
        Scheduler scheduler = mili();
        if (scheduler == null) {
            this.fallback("entity", r);
            return;
        }
        scheduler.forEntity(entity).runDelayed(ctx -> {
            try {
                ctx.checkAlive();
                r.run();
            } catch (EntityOrphanedException e) {
                if (retired != null) {
                    retired.run();
                }
            }
        }, Math.max(0L, delayTicks));
    }

    private SchedulerTask repeatGlobal(Runnable r, long delay, long period) {
        MiliRepeatingTask handle = new MiliRepeatingTask();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                r.run();
            } catch (Throwable t) {
                this.warnRepeat(t);
            }
            if (handle.stopped()) {
                return;
            }
            handle.setCurrent(this.runGlobalLater(step[0], period));
        };
        handle.setCurrent(this.runGlobalLater(step[0], delay));
        return handle;
    }

    private SchedulerTask repeatRegion(World world, int x, int z, Runnable r, long delay, long period) {
        MiliRepeatingTask handle = new MiliRepeatingTask();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                r.run();
            } catch (Throwable t) {
                this.warnRepeat(t);
            }
            if (handle.stopped()) {
                return;
            }
            handle.setCurrent(this.runRegionLater(world, x, z, step[0], period));
        };
        handle.setCurrent(this.runRegionLater(world, x, z, step[0], delay));
        return handle;
    }

    private SchedulerTask repeatEntity(Entity entity, Runnable r, Runnable retired, long delay, long period) {
        MiliRepeatingTask handle = new MiliRepeatingTask();
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> this.submitEntity(entity, () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                r.run();
            } catch (Throwable t) {
                this.warnRepeat(t);
            }
            if (!handle.stopped()) {
                tick[0].run();
            }
        }, retired, Math.max(1L, period));
        this.submitEntity(entity, () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                r.run();
            } catch (Throwable t) {
                this.warnRepeat(t);
            }
            if (!handle.stopped()) {
                tick[0].run();
            }
        }, retired, Math.max(0L, delay));
        return handle;
    }

    private SchedulerTask repeatAsync(Runnable r, long delayTicks, long periodTicks) {
        MiliRepeatingTask handle = new MiliRepeatingTask();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (handle.stopped()) {
                return;
            }
            try {
                r.run();
            } catch (Throwable t) {
                this.warnRepeat(t);
            }
            if (handle.stopped()) {
                return;
            }
            handle.setCurrent(this.runAsyncLater(step[0], periodTicks));
        };
        handle.setCurrent(this.runAsyncLater(step[0], delayTicks));
        return handle;
    }

    private Location regionLocation(World world, int chunkX, int chunkZ) {
        return new Location(world, (chunkX << 4) + 8, 64, (chunkZ << 4) + 8);
    }

    private Scheduler mili() {
        try {
            return Mili.isSupported() ? Mili.scheduler() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void warnRepeat(Throwable t) {
        this.plugin.logger().warn("CraftEngine repeating task failed: " + t.getMessage());
    }

    /**
     * 调度器未就绪（LMili RegionTickPool 尚未初始化）时的兜底：交回全局区域调度器，
     * 由服务端桥接投到全局 tick 线程，任务不至于静默丢失。
     */
    private void fallback(String kind, Runnable r) {
        if (this.degradedWarned.compareAndSet(false, true)) {
            this.plugin.logger().warn("LMili scheduler is not ready, " + kind
                    + " tasks are temporarily dispatched via the global region scheduler until it becomes ready.");
        }
        Bukkit.getServer().getGlobalRegionScheduler().execute(this.plugin.javaPlugin(), r);
    }
}
