package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.*;
import io.github.devkruidenier.landward.storage.sqlite.SqliteLandStorage;
import org.bukkit.*;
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
            return WarpSafety.landingHeight(scheduler,world,absent);
        }).thenCompose(landing -> {
            check(landing.isEmpty(),"Missing chunks fail closed without generation",assertions);
            return verifyNonFoliaLoadFailure(plugin, assertions);
        }).thenApply(ignored -> {
            plugin.getLogger().info("REGION-PROBE-THREADS "+threads);
            return assertions.get();
        }).whenComplete((value,error)->{try{storage.close();}catch(Exception ignored){}});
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
