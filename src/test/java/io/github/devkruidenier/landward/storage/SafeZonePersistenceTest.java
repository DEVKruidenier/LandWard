package io.github.devkruidenier.landward.storage;

import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.EnvironmentSettings;
import io.github.devkruidenier.landward.model.MemberPermissions;
import io.github.devkruidenier.landward.model.SafeZoneProfile.Rule;
import io.github.devkruidenier.landward.storage.migration.StorageSnapshotBackup;
import io.github.devkruidenier.landward.storage.sqlite.SqliteLandStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SafeZonePersistenceTest {
    @TempDir Path directory;

    @Test
    void preservesLegacyZoneAndKeepsSameNamedZonesIndependentThroughBackupAndImport() throws Exception {
        try (var source = new SqliteLandStorage(directory.resolve("source.db"));
             var target = new SqliteLandStorage(directory.resolve("target.db"))) {
            source.initialize();
            var manager = new LandManager(source);
            manager.load();
            var world = UUID.randomUUID();
            var legacyChunk = new ChunkPosition(world, 0, 0);
            var secondChunk = new ChunkPosition(world, 1, 0);
            var extension = new ChunkPosition(world, 2, 0);
            var thirdChunk = new ChunkPosition(world, 3, 0);
            var member = UUID.randomUUID();
            var legacy = manager.claimAdministration("Old spawn", legacyChunk).land().id();
            manager.addAdministrativeMember(legacy, member);
            manager.updateAdministrativeMemberPermission(legacy, member, MemberPermissions.Permission.BUILD, false);
            var legacyRights = manager.permissions(member, legacy);

            manager.initializeSafeZones(Set.of(Rule.DOORS));
            assertEquals("Old spawn", manager.safeZone(legacy).customName());
            assertEquals(1, manager.safeZone(legacy).number());
            assertEquals(Set.of(Rule.DOORS), manager.safeZone(legacy).publicRules());
            assertEquals(legacyRights, manager.permissions(member, legacy));
            var second = manager.createSafeZone("Test", secondChunk, Set.of(Rule.DOORS)).land().id();
            var third = manager.createSafeZone("Test2", thirdChunk, Set.of(Rule.DOORS)).land().id();
            manager.claimSafeZone(second, extension);
            manager.claimSafeZone(second, legacyChunk);
            manager.renameSafeZone(second, "");
            manager.renameSafeZone(third, "");
            manager.toggleSafeZoneRule(second, Rule.CONTAINERS);
            manager.toggleEnvironment(second, member, true, EnvironmentSettings.Rule.FALL_DAMAGE);

            var snapshot = source.load();
            var backup = new StorageSnapshotBackup();
            var file = directory.resolve("zones.lwbak");
            backup.write(file, snapshot);
            var recovered = backup.read(file);
            assertEquals(snapshot, recovered);
            target.initialize();
            target.importSnapshotAtomically(recovered);
            assertEquals(snapshot, target.load());
            var restored = new LandManager(target);
            restored.load();
            assertEquals(3, restored.administrativeLandCount());
            assertEquals("", restored.safeZone(second).customName());
            assertEquals("", restored.safeZone(third).customName());
            assertEquals(2, restored.safeZone(second).number());
            assertEquals(3, restored.safeZone(third).number());
            assertEquals(Set.of(Rule.DOORS, Rule.CONTAINERS), restored.safeZone(second).publicRules());
            assertEquals(Set.of(Rule.DOORS), restored.safeZone(third).publicRules());
            assertEquals(legacy, restored.landAt(legacyChunk).orElseThrow().id());
            assertEquals(second, restored.landAt(extension).orElseThrow().id());
            assertEquals(legacyRights, restored.permissions(member, legacy));
            assertEquals(MemberPermissions.NONE, restored.permissions(member, second));
            assertTrue(restored.deleteAdministrativeLand(second).isPresent());
            assertTrue(restored.landAt(extension).isEmpty());
            assertEquals(third, restored.landAt(thirdChunk).orElseThrow().id());
            assertEquals(3, restored.safeZone(third).number());
        }
    }
}
