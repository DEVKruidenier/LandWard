package io.github.devkruidenier.landward.claim;

import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.ClaimedChunk;
import io.github.devkruidenier.landward.model.EnvironmentSettings;
import io.github.devkruidenier.landward.model.Land;
import io.github.devkruidenier.landward.model.LandProtectionSettings;
import io.github.devkruidenier.landward.model.MemberPermissions;
import io.github.devkruidenier.landward.storage.sqlite.SqliteLandStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ConcurrentClaimTest {
    @TempDir Path directory;

    @Test
    void confirmationsAffectOnlyTheSelectedLand() throws Exception {
        try (var storage = new SqliteLandStorage(directory.resolve("confirmed-land.db"))) {
            storage.initialize();
            var manager = new LandManager(storage);
            manager.load();
            var world = UUID.randomUUID();
            var owner = UUID.randomUUID();
            var selected = manager.create(owner, "Original", new ChunkPosition(world, 1, 0)).land();
            var newOwner = UUID.randomUUID();
            manager.transferOwnership(selected.id(), newOwner);
            var replacement = manager.create(owner, "Replacement", new ChunkPosition(world, 2, 0)).land();

            assertTrue(manager.deleteOwnedLand(owner, selected.id()).isEmpty());
            assertEquals(selected.id(), manager.deletePlayerLandById(selected.id()).orElseThrow().id());
            assertEquals(replacement.id(), manager.ownedBy(owner).orElseThrow().id());
            assertEquals(List.of(replacement.id()), storage.load().lands().stream().map(Land::id).toList());
        }
    }

    @Test
    void selectedZoneCannotDeleteOrUnclaimItsReplacement() throws Exception {
        try (var storage = new SqliteLandStorage(directory.resolve("confirmed-zone.db"))) {
            storage.initialize();
            var manager = new LandManager(storage);
            manager.load();
            var position = new ChunkPosition(UUID.randomUUID(), 0, 0);
            var selected = manager.claimAdministration(position).land();
            assertTrue(manager.deleteAdministrativeLand(selected.id()).isPresent());
            var replacement = manager.claimAdministration(position).land();

            assertTrue(manager.deleteAdministrativeLand(selected.id()).isEmpty());
            assertTrue(manager.deletePlayerLandById(replacement.id()).isEmpty());
            assertEquals(LandManager.AdminUnclaimStatus.UNCLAIMED, manager.adminUnclaim(position, selected.id()).status());
            assertEquals(replacement.id(), manager.landAt(position).orElseThrow().id());
            assertEquals(replacement.id(), storage.load().claims().getFirst().landId());
        }
    }

    @Test
    void confirmedUnclaimDoesNotDeleteOtherChunksAddedSinceSelection() throws Exception {
        try (var storage = new SqliteLandStorage(directory.resolve("confirmed-unclaim.db"))) {
            storage.initialize();
            var manager = new LandManager(storage);
            manager.load();
            var world = UUID.randomUUID();
            var owner = UUID.randomUUID();
            var selected = new ChunkPosition(world, 0, 0);
            var land = manager.create(owner, "Selected", selected).land();
            var added = new ChunkPosition(world, 1, 0);
            manager.claim(owner, added, 2, true);

            var result = manager.unclaimFromMap(owner, selected, land.id());
            assertEquals(LandManager.UnclaimStatus.UNCLAIMED_SUCCESS, result.status());
            assertEquals(1, result.claimCount());
            assertEquals(land.id(), manager.landAt(added).orElseThrow().id());
            assertEquals(List.of(new ClaimedChunk(added, land.id())), storage.load().claims());
            assertEquals(LandManager.UnclaimStatus.LAST_CHUNK, manager.unclaim(owner, added).status());
            assertEquals(0, manager.unclaimFromMap(owner, added, land.id()).claimCount());
            assertTrue(storage.load().lands().isEmpty());
        }
    }

    @Test
    void environmentalReadsKeepLegacyRulesUntilTheClaimIsRemoved() throws Exception {
        try (var storage = new SqliteLandStorage(directory.resolve("legacy-environment.db"))) {
            storage.initialize();
            var position = new ChunkPosition(UUID.randomUUID(), 0, 0);
            var land = new Land(UUID.randomUUID(), UUID.randomUUID(), "Legacy", Instant.EPOCH,
                    MemberPermissions.FULL, LandProtectionSettings.DEFAULT);
            storage.insertLandWithClaim(land, new ClaimedChunk(position, land.id()));
            var manager = new LandManager(storage);
            manager.load();

            assertFalse(manager.environmentAllows(position, EnvironmentSettings.Rule.FIRE_SPREAD));
            manager.toggleEnvironment(land.id(), land.ownerId(), false, EnvironmentSettings.Rule.FIRE_SPREAD);
            assertTrue(manager.environmentAllows(position, EnvironmentSettings.Rule.FIRE_SPREAD));
            manager.toggleEnvironment(land.id(), land.ownerId(), false, EnvironmentSettings.Rule.FIRE_SPREAD);
            assertFalse(manager.environmentAllows(position, EnvironmentSettings.Rule.FIRE_SPREAD));
            manager.deleteOwnedLand(land.ownerId());
            assertTrue(manager.environmentAllows(position, EnvironmentSettings.Rule.FIRE_SPREAD));
        }
    }

    @Test void concurrentEnvironmentChangesPersistAndFormerOwnerCannotChangeSettings() throws Exception {
        try(var storage=new SqliteLandStorage(directory.resolve("settings.db"));var pool=Executors.newFixedThreadPool(8)) {
            storage.initialize();var manager=new LandManager(storage);manager.load();
            UUID owner=UUID.randomUUID();
            var land=manager.create(owner,"Settings",new ChunkPosition(UUID.randomUUID(),0,0)).land();
            var initial=manager.features(land.id()).environment();
            var work=new ArrayList<Future<?>>();
            for(var rule:io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.values()) {
                work.add(pool.submit(()->{manager.toggleEnvironment(land.id(),owner,false,rule);return null;}));
            }
            for(var done:work)done.get(10,TimeUnit.SECONDS);
            for(var rule:io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.values())
                assertEquals(!initial.allows(rule),manager.features(land.id()).environment().allows(rule));
            var persisted=new LandManager(storage);persisted.load();
            assertEquals(manager.features(land.id()),persisted.features(land.id()));
            manager.transferOwnership(land.id(),UUID.randomUUID());
            var before=manager.features(land.id());
            manager.toggleEnvironment(land.id(),owner,false,io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.FIRE_SPREAD);
            assertEquals(before,manager.features(land.id()));
        }
    }
    @Test void twoRegionsCannotCreateOverlappingClaimsOrLoseDurableUpdates() throws Exception {
        try(var storage=new SqliteLandStorage(directory.resolve("concurrent.db"));var pool=Executors.newFixedThreadPool(8)) {
            storage.initialize();var manager=new LandManager(storage);manager.load();
            var world=UUID.randomUUID();var contested=new ChunkPosition(world,10,10);
            CountDownLatch start=new CountDownLatch(1);
            var work=new ArrayList<Future<LandManager.CreateResult>>();
            for(int i=0;i<16;i++) {final int n=i;work.add(pool.submit(()->{start.await();return manager.create(UUID.randomUUID(),"Race "+n,contested);}));}
            start.countDown();int successes=0;
            for(var result:work)if(result.get(10,TimeUnit.SECONDS).status()==LandManager.CreateStatus.CREATED)successes++;
            assertEquals(1,successes);assertEquals(1,storage.load().lands().size());assertEquals(1,storage.load().claims().size());
            var first=manager.landAt(contested).orElseThrow();
            var edits=new ArrayList<Future<?>>();
            for(int i=1;i<=8;i++){final int offset=i;edits.add(pool.submit(()->{manager.claim(first.ownerId(),new ChunkPosition(world,10+offset,10),-1,false);return null;}));}
            for(var edit:edits)edit.get(10,TimeUnit.SECONDS);
            assertEquals(9,manager.claimCount(first.id()));
            var restarted=new LandManager(storage);restarted.load();assertEquals(manager.claims(),restarted.claims());
        }
    }
}
