package net.momirealms.craftengine.bukkit.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.util.Vector;

import java.util.concurrent.CompletableFuture;

public final class EventUtils {
    private EventUtils() {}

    public static void fireAndForget(Event event) {
        // LMili 的 SchedulerWorker 被判定为主线程，Async 事件在其上触发会被服务端拒绝，故切到公共池重发
        if (event.isAsynchronous() && Bukkit.isPrimaryThread()) {
            CompletableFuture.runAsync(() -> Bukkit.getPluginManager().callEvent(event));
            return;
        }
        Bukkit.getPluginManager().callEvent(event);
    }

    public static boolean fireAndCheckCancel(Event event) {
        if (!(event instanceof Cancellable cancellable))
            throw new IllegalArgumentException("Only cancellable events are allowed here");
        Bukkit.getPluginManager().callEvent(event);
        return cancellable.isCancelled();
    }

    @SuppressWarnings("deprecation")
    public static Location getInteractionPoint(PlayerInteractEvent event) {
        Vector clickedPosition = event.getClickedPosition();
        if (clickedPosition == null) {
            return null;
        }
        return event.getClickedBlock().getLocation().add(clickedPosition);
    }
}
