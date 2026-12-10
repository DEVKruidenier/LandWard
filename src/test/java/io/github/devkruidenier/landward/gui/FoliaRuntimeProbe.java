package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.blockprotection.BlockKey;
import io.github.devkruidenier.landward.blockprotection.ProtectionActor;
import io.github.devkruidenier.landward.blockprotection.ProtectionService;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.*;
import io.github.devkruidenier.landward.storage.sqlite.SqliteLandStorage;
import org.bukkit.*;
import org.bukkit.entity.Player;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only code injected into LandWard's loader, never shipped in the plugin. */
public final class FoliaRuntimeProbe {
    public static CompletableFuture<Integer> run(LandWardPlugin plugin) throws Exception {
        World world=Bukkit.getWorlds().getFirst();
        var scheduler=plugin.scheduler();
        var assertions=new AtomicInteger();
        var storage=new SqliteLandStorage(plugin.getDataFolder().toPath().resolve("folia-probe-"+UUID.randomUUID()+".db"));
        storage.initialize();var manager=new LandManager(storage);manager.load();
        var contested=new ChunkPosition(world.getUID(),500,500);
        var threads=ConcurrentHashMap.<String>newKeySet();
        var work=new ArrayList<CompletableFuture<Void>>();
        // Two far-apart loaded regions execute storage operations concurrently.
        for(int cx:new int[]{0,256}) {
            work.add(prepare(plugin,world,cx,0).thenCompose(chunk -> scheduler.atChunk(world,cx,0,()->{
                check(!scheduler.folia() || Bukkit.isOwnedByCurrentRegion(world,cx,0),"Chunk owner",assertions);
                threads.add(Thread.currentThread().getName());
                try {manager.create(UUID.randomUUID(),"Region "+cx,contested);}
                catch(Exception error){throw new CompletionException(error);}
                return null;
            })));
        }
        // Prepare both chunks that the player's collision box will overlap.
        for(int cx:new int[]{256,257}) work.add(prepare(plugin,world,cx,0).thenCompose(chunk -> scheduler.atChunk(world,cx,0,()->{
            for(int x=cx*16;x<cx*16+16;x++)for(int z=7;z<=9;z++){
                world.getBlockAt(x,100,z).setType(Material.STONE,false);
                for(int y=101;y<=103;y++)world.getBlockAt(x,y,z).setType(y==103?Material.STONE:Material.AIR,false);
            }
            return null;
        })));
        LandWarp warp=new LandWarp(UUID.randomUUID(),"Boundary indoor",world.getUID(),256*16+15.95,101,8.85,137.54298F,-22.513847F);
        LandWarp floating = new LandWarp(UUID.randomUUID(), "Former furniture", world.getUID(), warp.x(),
                warp.y() + 0.5625, warp.z(), warp.yaw(), warp.pitch());
        LandWarp tooHigh = new LandWarp(UUID.randomUUID(), "High air", world.getUID(), warp.x(),
                warp.y() + 1.0625, warp.z(), warp.yaw(), warp.pitch());
        return CompletableFuture.allOf(work.toArray(CompletableFuture[]::new)).thenCompose(ignored -> {
            try {
                check(manager.totalClaimCount()==1 && storage.load().lands().size()==1,"No competing claim overwrite",assertions);
                var reloaded=new LandManager(storage);reloaded.load();
                check(reloaded.claims().equals(manager.claims()),"Restart persistence",assertions);
                check(!threads.isEmpty(),"Region callbacks ran",assertions);
                verifyTravelRejections(plugin, manager, contested, world, assertions);
            }catch(Exception error){return CompletableFuture.<OptionalDouble>failedFuture(error);}
            return WarpSafety.landingHeight(scheduler,world,warp);
        }).thenCompose(landing -> {
            check(landing.orElseThrow()==warp.y(),"Exact indoor chunk-edge destination",assertions);
            return WarpSafety.landingHeight(scheduler,world,floating);
        }).thenCompose(landing -> {
            check(landing.orElseThrow()==warp.y(),"Floating destination settles onto the same indoor floor",assertions);
            return WarpSafety.landingHeight(scheduler,world,tooHigh);
        }).thenCompose(landing -> {
            check(landing.isEmpty(),"A floor more than one block below the warp is not selected",assertions);
            return scheduler.atChunk(world,257,0,()->{world.getBlockAt(257*16,101,8).setType(Material.STONE,false);return true;});
        }).thenCompose(ignored -> WarpSafety.landingHeight(scheduler,world,floating)).thenCompose(landing -> {
            check(landing.isEmpty(),"Neighbor chunk obstruction rejects the lower destination",assertions);
            return scheduler.atChunk(world,257,0,()->{world.getBlockAt(257*16,101,8).setType(Material.LAVA,false);return true;});
        }).thenCompose(ignored -> WarpSafety.landingHeight(scheduler,world,floating)).thenCompose(landing -> {
            check(landing.isEmpty(),"Neighbor chunk lava rejects the lower destination",assertions);
            return scheduler.atChunk(world,257,0,()->{world.getBlockAt(257*16,101,8).setType(Material.AIR,false);return true;});
        }).thenCompose(ignored -> WarpSafety.landingHeight(scheduler,world,warp)).thenCompose(landing -> {
            check(landing.orElseThrow()==warp.y(),"Restored clear destination",assertions);
            var absent=new LandWarp(UUID.randomUUID(),"Absent",world.getUID(),1600008,101,1600008,0,0);
            return WarpSafety.landingHeight(scheduler, world, absent).handle((height, error) -> {
                check(error != null && height == null,
                        "A missing chunk fails inspection without generation or an unsafe-collision result", assertions);
                return null;
            });
        }).thenCompose(ignored -> verifyBrittleIceLanding(scheduler, world, warp, assertions))
                .thenCompose(ignored -> verifyWorldProtection(plugin, manager, world, assertions))
                .thenCompose(ignored -> verifyNonFoliaLoadFailure(plugin, assertions)).thenApply(ignored -> {
            plugin.getLogger().info("REGION-PROBE-THREADS "+threads);
            return assertions.get();
        }).whenComplete((value,error)->{try{storage.close();}catch(Exception ignored){}});
    }

    private static CompletableFuture<Void> verifyBrittleIceLanding(io.github.devkruidenier.landward.platform.PlatformScheduler scheduler,
                                                                   World world, LandWarp warp, AtomicInteger assertions) {
        Material brittleIce = Material.getMaterial("BRITTLE_ICE");
        if (brittleIce == null) return CompletableFuture.completedFuture(null);
        return scheduler.atChunk(world, 257, 0, () -> {
            world.getBlockAt(257 * 16, 100, 8).setType(brittleIce, false);
            return true;
        }).thenCompose(ignored -> WarpSafety.landingHeight(scheduler, world, warp)).thenAccept(landing ->
                check(landing.isEmpty(), "Brittle ice is unsafe next to a chunk-edge landing", assertions));
    }

    private static CompletableFuture<Void> verifyWorldProtection(LandWardPlugin plugin, LandManager manager, World world,
                                                                  AtomicInteger assertions) {
        int x = 256 * 16 + 8;
        var block = new BlockKey(world.getUID(), x, 101, 8);
        UUID owner = UUID.randomUUID();
        UUID visitor = UUID.randomUUID();
        Player guest = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> visitor;
                    case "hasPermission" -> false;
                    default -> throw new AssertionError(method.getName());
                });
        return plugin.scheduler().atChunk(world, block.chunk().x(), block.chunk().z(), () -> {
            var config = plugin.getConfig();
            var oldEnabled = config.get("block-protection.enabled");
            var oldDisabled = config.get("claims.disabled-worlds");
            var chest = world.getBlockAt(block.x(), block.y(), block.z());
            var previous = chest.getBlockData();
            try (var protection = new ProtectionService(plugin, manager)) {
                var land = manager.create(owner, "World Switch Probe", block.chunk()).land();
                chest.setType(Material.COPPER_CHEST, false);
                var actor = new ProtectionActor(owner, true, true, true, false);
                manager.protect(actor, land.id(), "COPPER_CHEST", List.of(block), Map.of(), -1);
                config.set("block-protection.enabled", true);
                config.set("claims.disabled-worlds", List.of());
                var locked = manager.personalProtections().at(block);
                check(locked != null && protection.denied(guest, block) && protection.mechanical(block),
                        "Active world enforces personal storage and mechanics", assertions);
                config.set("claims.disabled-worlds", List.of(world.getName()));
                check(!protection.denied(guest, block) && !protection.mechanical(block),
                        "Disabled world pauses access and mechanical enforcement", assertions);
                check(locked.equals(manager.personalProtections().at(block)),
                        "Disabling preserves the valid lock record", assertions);
                config.set("claims.disabled-worlds", List.of());
                check(protection.denied(guest, block) && protection.mechanical(block),
                        "Re-enabled world restores lock enforcement", assertions);
            } catch (Exception failure) {
                throw new CompletionException(failure);
            } finally {
                config.set("claims.disabled-worlds", oldDisabled);
                config.set("block-protection.enabled", oldEnabled);
                chest.setBlockData(previous, false);
            }
            return null;
        });
    }
    private static void verifyTravelRejections(LandWardPlugin plugin, LandManager manager, ChunkPosition position,
                                               World source, AtomicInteger assertions) throws Exception {
        var land = manager.landAt(position).orElseThrow();
        var warp = new LandWarp(UUID.randomUUID(), "Travel feedback", position.worldId(),
                position.x() * 16 + .5, 101, position.z() * 16 + .5, 0, 0);
        manager.addWarp(land.ownerId(), land.id(), warp, 1);
        Player owner = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getWorld" -> source;
                    case "getUniqueId" -> land.ownerId();
                    case "hasPermission" -> false;
                    default -> throw new AssertionError(method.getName());
                });
        String disabledName = "warp-probe-disabled";
        World disabled = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getName")) return disabledName;
                    throw new AssertionError(method.getName());
                });
        var config = plugin.getConfig();
        var combatEnabled = config.get("integrations.combat-tag.enabled");
        var disabledWorlds = config.get("claims.disabled-worlds");
        var service = new WarpTeleportService(plugin, manager);
        try {
            config.set("integrations.combat-tag.enabled", false);
            config.set("claims.disabled-worlds", List.of(disabledName));
            check(service.travelRejection(owner, land.id(), warp, false, source) == null,
                    "Authorized warp passes travel checks", assertions);
            check("warps.access-denied".equals(service.travelRejection(owner, land.id(), warp, true, source)),
                    "Admin permission loss has its own travel feedback", assertions);
            check("warps.destination-world-unloaded".equals(service.travelRejection(owner, land.id(), warp, false, null)),
                    "Unloaded world has its own travel feedback", assertions);
            check("warps.destination-world-disabled".equals(service.travelRejection(owner, land.id(), warp, false, disabled)),
                    "Disabled world has its own travel feedback", assertions);
            manager.deleteWarp(land.ownerId(), land.id(), warp.id());
            check("warps.destination-missing".equals(service.travelRejection(owner, land.id(), warp, false, source)),
                    "Warp removed after selection has its own travel feedback", assertions);
        } finally {
            config.set("integrations.combat-tag.enabled", combatEnabled);
            config.set("claims.disabled-worlds", disabledWorlds);
        }
    }

    private static CompletableFuture<Void> verifyNonFoliaLoadFailure(LandWardPlugin plugin, AtomicInteger assertions) {
        var scheduler = plugin.scheduler();
        if (scheduler.folia()) return CompletableFuture.completedFuture(null);
        var expected = new IllegalStateException("Simulated world load failure");
        World failingWorld = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                (proxy, method, args) -> { throw expected; });
        return scheduler.atChunk(failingWorld, 0, 0, () -> {
            throw new AssertionError("Destination inspection ran after a load failure");
        }).orTimeout(5, TimeUnit.SECONDS).handle((value, error) -> {
            check(error == expected, "Failed Bukkit chunk load completed its future", assertions);
            return null;
        });
    }
    private static CompletableFuture<org.bukkit.Chunk> prepare(LandWardPlugin plugin,World world,int x,int z) {
        return plugin.scheduler().folia() ? world.getChunkAtAsync(x,z,true)
                : CompletableFuture.completedFuture(world.getChunkAt(x,z));
    }
    private static void check(boolean value,String detail,AtomicInteger assertions) {
        if(!value)throw new AssertionError(detail);assertions.incrementAndGet();
    }
}
