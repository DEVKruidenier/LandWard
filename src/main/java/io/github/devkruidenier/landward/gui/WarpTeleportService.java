package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.*;
import io.github.devkruidenier.landward.platform.TaskRegistration;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.EntityDamageEvent;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Warmups follow their player across regions; destination reads never block another region. */
public final class WarpTeleportService implements Listener {
    private final LandWardPlugin plugin;
    private final LandManager lands;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private static final class Pending {
        final UUID land; final LandWarp warp; final Location origin; final boolean admin;
        long remaining; TaskRegistration task;
        Pending(UUID land, LandWarp warp, Location origin, boolean admin, long ticks) {
            this.land=land; this.warp=warp; this.origin=origin; this.admin=admin; this.remaining=ticks;
        }
        void stop() { if (task != null) task.cancel(); }
    }
    public WarpTeleportService(LandWardPlugin plugin, LandManager lands) { this.plugin=plugin; this.lands=lands; }
    public void shutdown() { pending.values().forEach(Pending::stop); pending.clear(); }
    public void begin(Player player, UUID land, UUID warp, boolean admin) {
        if (!player.isOnline()) return;
        LandWarp selected = lands.findWarp(land, warp).orElse(null);
        if (selected == null) {
            tell(player, "warps.destination-missing");
            return;
        }
        World destination = Bukkit.getWorld(selected.worldId());
        String rejection = travelRejection(player, land, selected, admin, destination);
        if (rejection != null) {
            tell(player, rejection);
            return;
        }
        Pending request=new Pending(land, selected, player.getLocation().clone(), admin,
                Math.max(0, plugin.getConfig().getInt(admin ? "teleportation.admin-warp-delay-seconds" : "teleportation.warp-delay-seconds", 2)) * 20L);
        Pending old=pending.put(player.getUniqueId(), request); if(old!=null) old.stop();
        tell(player, "warps.warming");
        if(request.remaining==0) finish(player, request, destination);
        else request.task=plugin.scheduler().playerRepeat(player, () -> advance(player,request),1);
    }

    String travelRejection(Player player, UUID land, LandWarp warp, boolean admin, World destination) {
        if (!plugin.isLandWorld(player.getWorld())) return "claim.world-disabled";
        if (plugin.combatTags().isTagged(player)) return "warps.cancelled";
        if (lands.land(land).isEmpty()) return "warps.destination-missing";
        boolean hasAccess = admin ? player.hasPermission("landward.admin") : lands.canUseWarps(player.getUniqueId(), land);
        if (!hasAccess) return "warps.access-denied";
        if (lands.findWarp(land, warp.id()).filter(warp::equals).isEmpty()
                || lands.landAt(warp.chunk()).filter(value -> value.id().equals(land)).isEmpty()) {
            return "warps.destination-missing";
        }
        if (destination == null) return "warps.destination-world-unloaded";
        if (!plugin.isLandWorld(destination)) return "warps.destination-world-disabled";
        return null;
    }

    private String requestRejection(Player player, Pending request, World destination) {
        if (moved(player.getLocation(), request.origin)) return "warps.cancelled";
        return travelRejection(player, request.land, request.warp, request.admin, destination);
    }

    private void advance(Player player, Pending request) {
        if(pending.get(player.getUniqueId())!=request) {request.stop();return;}
        World destination = Bukkit.getWorld(request.warp.worldId());
        String rejection = requestRejection(player, request, destination);
        if (rejection != null) {
            reject(player, request, rejection);
            return;
        }
        if (--request.remaining <= 0) finish(player, request, destination);
    }

    private void finish(Player player, Pending request, World checkedWorld) {
        request.stop();
        LandWarp warp = request.warp;
        WarpSafety.landingHeight(plugin.scheduler(), checkedWorld, warp)
                .whenComplete((landingHeight,error) -> plugin.scheduler().player(player, () -> {
                    if (pending.get(player.getUniqueId()) != request) return;
                    World destination = Bukkit.getWorld(warp.worldId());
                    String rejection = requestRejection(player, request, destination);
                    if (rejection == null) {
                        if (error != null || destination != checkedWorld) rejection = "warps.destination-check-failed";
                        else if (landingHeight.isEmpty()) rejection = "warps.destination-unsafe";
                    }
                    if (rejection != null) {
                        reject(player, request, rejection);
                        return;
                    }
                    if (!pending.remove(player.getUniqueId(), request)) return;
                    Location target = new Location(destination, warp.x(), landingHeight.getAsDouble(), warp.z(), warp.yaw(), warp.pitch());
                    teleport(player, target);
                }));
    }

    private void teleport(Player player, Location destination) {
        try {
            plugin.scheduler().teleport(player, destination).whenComplete((ok, failure) ->
                    plugin.scheduler().player(player, () -> tell(player,
                            failure == null && Boolean.TRUE.equals(ok) ? "warps.complete" : "warps.teleport-failed")));
        } catch (RuntimeException failure) {
            tell(player, "warps.teleport-failed");
        }
    }

    private void reject(Player player, Pending request, String key) {
        if (pending.remove(player.getUniqueId(), request)) {
            request.stop();
            tell(player, key);
        }
    }

    static boolean moved(Location current, Location origin) {
        return !Objects.equals(current.getWorld(), origin.getWorld()) || current.getX() != origin.getX()
                || current.getY() != origin.getY() || current.getZ() != origin.getZ();
    }
    private void cancel(Player player) {
        Pending old=pending.remove(player.getUniqueId());
        if(old!=null) {old.stop();tell(player,"warps.cancelled");}
    }
    private void tell(Player player,String key) {player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player),key));}
    @EventHandler public void quit(PlayerQuitEvent event) {
        Pending old=pending.remove(event.getPlayer().getUniqueId());if(old!=null)old.stop();
    }
    @EventHandler(ignoreCancelled=true,priority=EventPriority.MONITOR) public void damage(EntityDamageEvent event) {
        if(event.getEntity() instanceof Player player && event.getFinalDamage()>0)cancel(player);
    }
    @EventHandler(ignoreCancelled=true,priority=EventPriority.MONITOR) public void move(PlayerMoveEvent event) {
        if(event.getTo()!=null && moved(event.getTo(),event.getFrom()))cancel(event.getPlayer());
    }
    public static int limit(Player player, int fallback) {
        var nodes = new HashSet<String>();
        for (var permission : player.getEffectivePermissions()) {
            if (!permission.getValue()) continue;
            nodes.add(permission.getPermission());
        }
        return WarpLimits.resolve(nodes, fallback);
    }
}
