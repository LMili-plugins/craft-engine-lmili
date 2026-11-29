package net.momirealms.craftengine.bukkit.plugin.scheduler;

import net.momirealms.craftengine.bukkit.plugin.BukkitCraftEngine;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.AbstractBukkitExecutor;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.MiliExecutor;
import net.momirealms.craftengine.core.plugin.scheduler.AbstractJavaScheduler;

/**
 * LMili 调度适配器。
 *
 * <p>异步任务走 CraftEngine 自有的并发池（与非 LMili 平台完全一致），不提交到
 * LMili 的全局（-1）车道：全局车道对同一 region 只允许一个执行者，启用主体一旦
 * 在全局任务里等待自己提交的异步子任务，就会永久死锁并占死全局 tick 线程。</p>
 */
public final class MiliSchedulerAdapter extends AbstractJavaScheduler {

    private final BukkitCraftEngine plugin;

    public MiliSchedulerAdapter(BukkitCraftEngine plugin) {
        super(plugin);
        this.plugin = plugin;
    }

    @Override
    public AbstractBukkitExecutor platform() {
        return new MiliExecutor(this.plugin);
    }
}
