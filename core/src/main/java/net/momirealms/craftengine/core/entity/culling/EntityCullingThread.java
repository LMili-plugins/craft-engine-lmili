package net.momirealms.craftengine.core.entity.culling;

import net.momirealms.craftengine.core.entity.player.Player;
import net.momirealms.craftengine.core.plugin.CraftEngine;
import net.momirealms.craftengine.core.plugin.config.Config;
import net.momirealms.craftengine.core.plugin.logger.Debugger;
import net.momirealms.craftengine.core.plugin.scheduler.PlatformExecutor;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;

import java.util.concurrent.atomic.AtomicBoolean;

public final class EntityCullingThread {
    private final PlatformExecutor platformExecutor;
    private final AtomicBoolean isRunning = new AtomicBoolean(false);
    private final int id;
    private final int threads;
    private SchedulerTask task;
    private int timer;

    public EntityCullingThread(int id, int threads, PlatformExecutor platformExecutor) {
        this.id = id;
        this.threads = threads;
        this.platformExecutor = platformExecutor;
    }

    public void start() {
        // 周期任务在全局 tick 线程串行触发，与实体状态访问处于同一线程
        long initialDelay = this.id * (50L / this.threads);
        this.task = this.platformExecutor.runRepeating(this::scheduleTask, Math.max(1L, initialDelay / 50L), 1L);
    }

    private void scheduleTask() {
        // 使用CAS操作，更安全
        if (!this.isRunning.compareAndSet(false, true)) {
            return;
        }

        try {
                int processed = 0;
                long startTime = System.nanoTime();

                for (Player player : CraftEngine.instance().networkManager().onlineUsers()) {
                    // 使用位运算确保非负，使用 threads 而不是 threads-1 确保均匀分布
                    if ((player.uuid().hashCode() & 0x7FFFFFFF) % this.threads == this.id) {
                        player.entityCullingTick();
                        processed++;
                    }
                }

                long duration = System.nanoTime() - startTime;
                if (Config.debugEntityCulling() && this.timer++ % 20 == 0) {
                    String value = String.format("EntityCullingThread-%d processed %d players in %sms",
                            this.id, processed, String.format("%.2f", duration / 1_000_000.0));
                    Debugger.ENTITY_CULLING.debug(() -> value);
                }
        } catch (Throwable t) {
            CraftEngine.instance().logger().error("Failed to run entity culling tick", t);
        } finally {
            this.isRunning.set(false);
        }
    }

    public void stop() {
        if (this.task != null) {
            this.task.cancel();
            this.task = null;
        }
    }
}