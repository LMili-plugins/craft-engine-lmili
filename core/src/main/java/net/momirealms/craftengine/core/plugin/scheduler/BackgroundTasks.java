package net.momirealms.craftengine.core.plugin.scheduler;

import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * 插件后台（IO）任务出口。
 *
 * <p>core 层不感知具体服务端实现，只依赖该抽象提交阻塞 IO 与固定延迟周期任务；
 * bukkit 侧由 LMili 调度设施实现，因此 core 内不再出现任何 {@code Thread} /
 * {@code ExecutorService}。</p>
 */
public interface BackgroundTasks {

    /** 提交一次阻塞 IO 任务。调用方不得假设任务在调用线程执行。 */
    Executor executor();

    /** 延迟执行一次后台任务（真实延迟队列，等待期间不占用工作线程）。 */
    SchedulerTask delayed(Runnable task, long delay, TimeUnit unit);

    /** 固定延迟周期任务：上一轮结束后再等待 periodMillis 才开始下一轮，不会叠加并发。 */
    SchedulerTask scheduleWithFixedDelay(Runnable task, long delayMillis, long periodMillis);

    /** 关闭时撤销尚未到期的任务。 */
    void shutdown();
}
