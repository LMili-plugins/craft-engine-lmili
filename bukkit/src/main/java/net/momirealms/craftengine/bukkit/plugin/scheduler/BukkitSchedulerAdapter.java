package net.momirealms.craftengine.bukkit.plugin.scheduler;

import net.momirealms.craftengine.bukkit.plugin.BukkitCraftEngine;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.AbstractBukkitExecutor;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.BukkitExecutor;
import net.momirealms.craftengine.bukkit.plugin.scheduler.impl.FoliaExecutor;
import net.momirealms.craftengine.core.plugin.scheduler.AbstractJavaScheduler;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerAdapter;
import net.momirealms.craftengine.core.plugin.scheduler.SchedulerTask;
import net.momirealms.craftengine.core.util.VersionHelper;

import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class BukkitSchedulerAdapter implements SchedulerAdapter {

    private final BukkitCraftEngine plugin;
    private final SchedulerAdapter delegate;

    public BukkitSchedulerAdapter(BukkitCraftEngine plugin) {
        this.plugin = plugin;
        if (VersionHelper.hasLmiliPatch) {
            this.delegate = new MiliSchedulerAdapter(plugin);
        } else {
            this.delegate = new AbstractJavaScheduler(plugin) {
                @Override
                public AbstractBukkitExecutor platform() {
                    if (VersionHelper.hasFoliaPatch) {
                        return new FoliaExecutor(BukkitSchedulerAdapter.this.plugin);
                    }
                    return new BukkitExecutor(BukkitSchedulerAdapter.this.plugin);
                }
            };
        }
    }

    public AbstractBukkitExecutor platform() {
        return (AbstractBukkitExecutor) this.delegate.platform();
    }

    @Override
    public Executor async() {
        return this.delegate.async();
    }

    @Override
    public SchedulerTask asyncLater(Runnable task, long delay, TimeUnit unit) {
        return this.delegate.asyncLater(task, delay, unit);
    }

    @Override
    public SchedulerTask asyncRepeating(Runnable task, long delay, long interval, TimeUnit unit) {
        return this.delegate.asyncRepeating(task, delay, interval, unit);
    }

    @Override
    public SchedulerTask asyncRepeating(Consumer<SchedulerTask> task, long delay, long interval, TimeUnit unit) {
        return this.delegate.asyncRepeating(task, delay, interval, unit);
    }

    @Override
    public void shutdownScheduler() {
        this.delegate.shutdownScheduler();
    }

    @Override
    public void shutdownExecutor() {
        this.delegate.shutdownExecutor();
    }
}
