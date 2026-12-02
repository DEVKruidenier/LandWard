package io.github.devkruidenier.landward.storage.sqlite;

import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.ClaimedChunk;
import io.github.devkruidenier.landward.model.Land;
import io.github.devkruidenier.landward.model.LandMember;
import io.github.devkruidenier.landward.model.MemberPermissions;
import io.github.devkruidenier.landward.model.LandProtectionSettings;
import io.github.devkruidenier.landward.storage.LandStorage;
import io.github.devkruidenier.landward.storage.StorageException;
import io.github.devkruidenier.landward.storage.StorageSnapshot;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public final class SqliteLandStorage implements LandStorage {

    private final String jdbcUrl;

    public SqliteLandStorage(Path databaseFile) {
        this.jdbcUrl = "jdbc:sqlite:" + databaseFile.toAbsolutePath();
    }

    @Override
    public void initialize() throws StorageException {
        try {
            Class.forName("org.sqlite.JDBC");
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode=WAL");
                connection.setAutoCommit(false);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS lands (
                            id TEXT PRIMARY KEY,
                            owner_uuid TEXT NOT NULL UNIQUE,
                            name TEXT NOT NULL COLLATE NOCASE UNIQUE,
                            created_at INTEGER NOT NULL,
                            member_build INTEGER NOT NULL DEFAULT 1,
                            member_containers INTEGER NOT NULL DEFAULT 1,
                            member_entities INTEGER NOT NULL DEFAULT 1,
                            member_pvp INTEGER NOT NULL DEFAULT 0,
                            allow_hostile_mob_kills INTEGER NOT NULL DEFAULT 1,
                            allow_passive_mob_kills INTEGER NOT NULL DEFAULT 1,
                            allow_hostile_mob_spawns INTEGER NOT NULL DEFAULT 1,
                            allow_doors INTEGER NOT NULL DEFAULT 1,
                            allow_interactions INTEGER NOT NULL DEFAULT 1
                        )
                        """);
                ensureLandColumns(connection);
                io.github.devkruidenier.landward.storage.FeatureStorage.initialize(connection);
                io.github.devkruidenier.landward.storage.BlockProtectionStorage.initialize(connection);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS claims (
                            world_uuid TEXT NOT NULL,
                            chunk_x INTEGER NOT NULL,
                            chunk_z INTEGER NOT NULL,
                            land_id TEXT NOT NULL,
                            PRIMARY KEY (world_uuid, chunk_x, chunk_z),
                            FOREIGN KEY (land_id) REFERENCES lands(id) ON DELETE CASCADE
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_claims_land_id ON claims(land_id)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS admin_lands (
                            land_id TEXT PRIMARY KEY,
                            FOREIGN KEY (land_id) REFERENCES lands(id) ON DELETE CASCADE
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS land_members (
                            land_id TEXT NOT NULL,
                            player_uuid TEXT NOT NULL,
                            can_build INTEGER NOT NULL,
                            can_containers INTEGER NOT NULL,
                            can_entities INTEGER NOT NULL,
                            PRIMARY KEY (land_id, player_uuid),
                            FOREIGN KEY (land_id) REFERENCES lands(id) ON DELETE CASCADE
                        )
                        """);
                connection.commit();
            }
        } catch (ClassNotFoundException | SQLException exception) {
            throw new StorageException("Could not initialize SQLite storage", exception);
        }
    }

    @Override
    public StorageSnapshot load() throws StorageException {
        List<Land> lands = new ArrayList<>();
        List<ClaimedChunk> claims = new ArrayList<>();
        List<LandMember> members = new ArrayList<>();
        List<UUID> adminLandIds = new ArrayList<>();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT id, owner_uuid, name, created_at, member_build, member_containers, member_entities, member_pvp, allow_hostile_mob_kills, allow_passive_mob_kills, allow_hostile_mob_spawns, allow_doors, allow_interactions FROM lands")) {
                while (result.next()) {
                    lands.add(new Land(
                            UUID.fromString(result.getString("id")),
                            UUID.fromString(result.getString("owner_uuid")),
                            result.getString("name"),
                            Instant.ofEpochMilli(result.getLong("created_at")),
                            new MemberPermissions(result.getBoolean("member_build"), result.getBoolean("member_containers"), result.getBoolean("member_entities")),
                            new LandProtectionSettings(result.getBoolean("member_pvp"), result.getBoolean("allow_hostile_mob_kills"), result.getBoolean("allow_passive_mob_kills"), result.getBoolean("allow_hostile_mob_spawns"), result.getBoolean("allow_doors"), result.getBoolean("allow_interactions"))
                    ));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT land_id FROM admin_lands")) {
                while (result.next()) adminLandIds.add(UUID.fromString(result.getString("land_id")));
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(
                         "SELECT world_uuid, chunk_x, chunk_z, land_id FROM claims"
                 )) {
                while (result.next()) {
                    claims.add(new ClaimedChunk(
                            new ChunkPosition(
                                    UUID.fromString(result.getString("world_uuid")),
                                    result.getInt("chunk_x"),
                                    result.getInt("chunk_z")
                            ),
                            UUID.fromString(result.getString("land_id"))
                    ));
                }
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(
                         "SELECT land_id, player_uuid, can_build, can_containers, can_entities FROM land_members"
                 )) {
                while (result.next()) {
                    members.add(new LandMember(
                            UUID.fromString(result.getString("land_id")),
                            UUID.fromString(result.getString("player_uuid")),
                            new MemberPermissions(
                                    result.getBoolean("can_build"),
                                    result.getBoolean("can_containers"),
                                    result.getBoolean("can_entities")
                            )
                    ));
                }
            }
            StorageSnapshot snapshot = new StorageSnapshot(List.copyOf(lands), List.copyOf(claims), List.copyOf(members), List.copyOf(adminLandIds), io.github.devkruidenier.landward.storage.FeatureStorage.load(connection),
                    io.github.devkruidenier.landward.storage.BlockProtectionStorage.load(connection),
                    io.github.devkruidenier.landward.storage.BlockProtectionStorage.placements(connection));
            connection.commit();
            return snapshot;
        } catch (SQLException | IllegalArgumentException exception) {
            throw new StorageException("Could not load SQLite data", exception);
        }
    }

    @Override
    public void importSnapshotAtomically(StorageSnapshot snapshot) throws StorageException {
        writeSnapshotAtomically(snapshot, false);
    }

    @Override
    public void clearSnapshotAtomically() throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try { clearSnapshot(connection); connection.commit(); }
            catch (SQLException exception) { connection.rollback(); throw exception; }
        } catch (SQLException exception) { throw new StorageException("Could not clear SQLite snapshot", exception); }
    }

    private void writeSnapshotAtomically(StorageSnapshot snapshot, boolean replace) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                for (Land land : snapshot.lands()) insertLand(connection, land);
                for (UUID landId : snapshot.adminLandIds()) {
                    try (PreparedStatement statement = connection.prepareStatement("INSERT INTO admin_lands(land_id) VALUES (?)")) {
                        statement.setString(1, landId.toString());
                        statement.executeUpdate();
                    }
                }
                for (ClaimedChunk claim : snapshot.claims()) insertClaim(connection, claim);
                for (LandMember member : snapshot.members()) insertMember(connection, member);
                for (var features : snapshot.features()) io.github.devkruidenier.landward.storage.FeatureStorage.insert(connection, features);
                for (var placement : snapshot.placements()) io.github.devkruidenier.landward.storage.BlockProtectionStorage.placement(connection, placement);
                for (var protection : snapshot.protections()) io.github.devkruidenier.landward.storage.BlockProtectionStorage.insert(connection, protection);
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new StorageException("Could not atomically import SQLite snapshot", exception);
        }
    }

    private void clearSnapshot(Connection connection) throws SQLException {
        io.github.devkruidenier.landward.storage.BlockProtectionStorage.clear(connection);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM land_warps");
            statement.executeUpdate("DELETE FROM safe_zone_profiles");
            statement.executeUpdate("DELETE FROM land_environment");
            statement.executeUpdate("DELETE FROM land_members");
            statement.executeUpdate("DELETE FROM claims");
            statement.executeUpdate("DELETE FROM admin_lands");
            statement.executeUpdate("DELETE FROM lands");
        }
    }

    @Override
    public void insertLand(Land land) throws StorageException {
        String sql = "INSERT INTO lands(id, owner_uuid, name, created_at, member_build, member_containers, member_entities, member_pvp, allow_hostile_mob_kills, allow_passive_mob_kills, allow_hostile_mob_spawns, allow_doors, allow_interactions) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            bindLand(statement, land);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new StorageException("Could not save land", exception);
        }
    }

    @Override
    public void insertLandWithClaim(Land land, ClaimedChunk claim) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO lands(id, owner_uuid, name, created_at, member_build, member_containers, member_entities, member_pvp, allow_hostile_mob_kills, allow_passive_mob_kills, allow_hostile_mob_spawns, allow_doors, allow_interactions) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                )) {
                    bindLand(statement, land);
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO claims(world_uuid, chunk_x, chunk_z, land_id) VALUES (?, ?, ?, ?)"
                )) {
                    statement.setString(1, claim.position().worldId().toString());
                    statement.setInt(2, claim.position().x());
                    statement.setInt(3, claim.position().z());
                    statement.setString(4, claim.landId().toString());
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new StorageException("Could not save land and initial claim", exception);
        }
    }

    @Override
    public void insertAdminLandWithClaim(Land land, ClaimedChunk claim) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                insertLandAndClaim(connection, land, claim);
                try (PreparedStatement statement = connection.prepareStatement("INSERT INTO admin_lands(land_id) VALUES (?)")) {
                    statement.setString(1, land.id().toString());
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new StorageException("Could not save administrative land and initial claim", exception);
        }
    }

    @Override
    public void updateLandName(UUID landId, String name) throws StorageException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "UPDATE lands SET name = ? WHERE id = ?"
        )) {
            statement.setString(1, name);
            statement.setString(2, landId.toString());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new StorageException("Could not rename land", exception);
        }
    }

    @Override
    public void updateLandOwner(UUID landId, UUID ownerId) throws StorageException {
        try(Connection connection=connection()) {
            connection.setAutoCommit(false);
            try { io.github.devkruidenier.landward.storage.BlockProtectionStorage.transfer(connection,landId,ownerId); connection.commit(); }
            catch(SQLException e) { connection.rollback(); throw e; }
        } catch(SQLException e) { throw new StorageException("Could not atomically transfer land and reconcile protections",e); }
    }

    @Override public void updateLandMemberPermissions(UUID landId, MemberPermissions permissions) throws StorageException { updateLandPermissions(landId, permissions); }
    @Override public void updateLandProtectionSettings(UUID landId, LandProtectionSettings settings) throws StorageException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement("UPDATE lands SET member_pvp = ?, allow_hostile_mob_kills = ?, allow_passive_mob_kills = ?, allow_hostile_mob_spawns = ?, allow_doors = ?, allow_interactions = ? WHERE id = ?")) {
            bindProtectionSettings(statement, settings, 1); statement.setString(7, landId.toString()); statement.executeUpdate();
        } catch (SQLException exception) { throw new StorageException("Could not update land protection settings", exception); }
    }
    @Override public void updateAllMemberPermissions(UUID landId, MemberPermissions permissions) throws StorageException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement("UPDATE land_members SET can_build = ?, can_containers = ?, can_entities = ? WHERE land_id = ?")) {
            statement.setBoolean(1, permissions.build()); statement.setBoolean(2, permissions.containers()); statement.setBoolean(3, permissions.entities()); statement.setString(4, landId.toString()); statement.executeUpdate();
        } catch (SQLException exception) { throw new StorageException("Could not update all land members", exception); }
    }

    @Override
    public void insertClaim(ClaimedChunk claim) throws StorageException {
        String sql = "INSERT INTO claims(world_uuid, chunk_x, chunk_z, land_id) VALUES (?, ?, ?, ?)";
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, claim.position().worldId().toString());
            statement.setInt(2, claim.position().x());
            statement.setInt(3, claim.position().z());
            statement.setString(4, claim.landId().toString());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new StorageException("Could not save claim", exception);
        }
    }

    @Override
    public void deleteClaim(ClaimedChunk claim) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                io.github.devkruidenier.landward.storage.FeatureStorage.deleteChunkWarps(connection, claim);
                io.github.devkruidenier.landward.storage.BlockProtectionStorage.removeChunk(connection, claim);
                try (var statement = connection.prepareStatement("DELETE FROM claims WHERE world_uuid = ? AND chunk_x = ? AND chunk_z = ? AND land_id = ?")) {
                    statement.setString(1, claim.position().worldId().toString()); statement.setInt(2, claim.position().x());
                    statement.setInt(3, claim.position().z()); statement.setString(4, claim.landId().toString()); statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException exception) { connection.rollback(); throw exception; }
        } catch (SQLException exception) { throw new StorageException("Could not remove claim and its warps", exception); }
    }

    @Override
    public void deleteLand(UUID landId) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                deleteLandRecords(connection, landId);
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new StorageException("Could not delete land", exception);
        }
    }

    @Override
    public void insertMember(LandMember member) throws StorageException {
        String sql = "INSERT INTO land_members(land_id, player_uuid, can_build, can_containers, can_entities) VALUES (?, ?, ?, ?, ?)";
        writeMember(sql, member, "Could not save land member");
    }

    @Override
    public void updateMember(LandMember member) throws StorageException {
        String sql = "UPDATE land_members SET can_build = ?, can_containers = ?, can_entities = ? WHERE land_id = ? AND player_uuid = ?";
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setBoolean(1, member.permissions().build());
            statement.setBoolean(2, member.permissions().containers());
            statement.setBoolean(3, member.permissions().entities());
            statement.setString(4, member.landId().toString());
            statement.setString(5, member.playerId().toString());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new StorageException("Could not update land member", exception);
        }
    }

    @Override
    public void deleteMember(UUID landId, UUID playerId) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                io.github.devkruidenier.landward.storage.BlockProtectionStorage.removeMember(connection, landId, playerId);
                try (var s = connection.prepareStatement("DELETE FROM land_members WHERE land_id=? AND player_uuid=?")) {
                    s.setString(1,landId.toString()); s.setString(2,playerId.toString()); s.executeUpdate();
                }
                connection.commit();
            } catch(SQLException e) { connection.rollback(); throw e; }
        } catch(SQLException e) { throw new StorageException("Could not atomically remove member and personal protections",e); }
    }

    @Override
    public String type() {
        return "SQLITE";
    }

    @Override
    public void writeBlockProtections(java.util.List<io.github.devkruidenier.landward.blockprotection.BlockProtection> saves,
            java.util.List<UUID> removes, java.util.List<io.github.devkruidenier.landward.blockprotection.BlockPlacement> placements,
            java.util.List<io.github.devkruidenier.landward.blockprotection.BlockKey> forget) throws StorageException {
        try(Connection connection=connection()) {
            connection.setAutoCommit(false);
            try {
                for(var b:forget) io.github.devkruidenier.landward.storage.BlockProtectionStorage.forget(connection,b);
                for(var id:removes) io.github.devkruidenier.landward.storage.BlockProtectionStorage.delete(connection,id);
                for(var p:placements) io.github.devkruidenier.landward.storage.BlockProtectionStorage.placement(connection,p);
                for(var p:saves) io.github.devkruidenier.landward.storage.BlockProtectionStorage.save(connection,p);
                connection.commit();
            } catch(SQLException e) { connection.rollback(); throw e; }
        } catch(SQLException e) { throw new StorageException("Could not persist personal block protection transaction",e); }
    }

    private Connection connection() throws SQLException {
        Connection connection = DriverManager.getConnection(jdbcUrl);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=5000");
        } catch (SQLException failure) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        return connection;
    }

    private void writeMember(String sql, LandMember member, String failureMessage) throws StorageException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, member.landId().toString());
            statement.setString(2, member.playerId().toString());
            statement.setBoolean(3, member.permissions().build());
            statement.setBoolean(4, member.permissions().containers());
            statement.setBoolean(5, member.permissions().entities());
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new StorageException(failureMessage, exception);
        }
    }

    private static void insertLandAndClaim(Connection connection, Land land, ClaimedChunk claim) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO lands(id, owner_uuid, name, created_at, member_build, member_containers, member_entities, member_pvp, allow_hostile_mob_kills, allow_passive_mob_kills, allow_hostile_mob_spawns, allow_doors, allow_interactions) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            bindLand(statement, land);
            statement.executeUpdate();
        }
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO claims(world_uuid, chunk_x, chunk_z, land_id) VALUES (?, ?, ?, ?)")) {
            statement.setString(1, claim.position().worldId().toString());
            statement.setInt(2, claim.position().x());
            statement.setInt(3, claim.position().z());
            statement.setString(4, claim.landId().toString());
            statement.executeUpdate();
        }
    }

    private static void insertLand(Connection connection, Land land) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO lands(id, owner_uuid, name, created_at, member_build, member_containers, member_entities, member_pvp, allow_hostile_mob_kills, allow_passive_mob_kills, allow_hostile_mob_spawns, allow_doors, allow_interactions) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            bindLand(statement, land);
            statement.executeUpdate();
        }
    }

    private static void deleteLandRecords(Connection connection, UUID landId) throws SQLException {
        io.github.devkruidenier.landward.storage.BlockProtectionStorage.removeLand(connection, landId);
        String id = landId.toString();
        for (String table : List.of("land_warps", "safe_zone_profiles", "land_environment", "land_members", "claims", "admin_lands", "lands")) {
            String column = table.equals("lands") ? "id" : "land_id";
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM " + table + " WHERE " + column + " = ?")) {
                statement.setString(1, id);
                statement.executeUpdate();
            }
        }
    }

    private static void insertClaim(Connection connection, ClaimedChunk claim) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO claims(world_uuid, chunk_x, chunk_z, land_id) VALUES (?, ?, ?, ?)")) {
            statement.setString(1, claim.position().worldId().toString());
            statement.setInt(2, claim.position().x());
            statement.setInt(3, claim.position().z());
            statement.setString(4, claim.landId().toString());
            statement.executeUpdate();
        }
    }

    private static void insertMember(Connection connection, LandMember member) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO land_members(land_id, player_uuid, can_build, can_containers, can_entities) VALUES (?, ?, ?, ?, ?)")) {
            statement.setString(1, member.landId().toString());
            statement.setString(2, member.playerId().toString());
            statement.setBoolean(3, member.permissions().build());
            statement.setBoolean(4, member.permissions().containers());
            statement.setBoolean(5, member.permissions().entities());
            statement.executeUpdate();
        }
    }

    private void updateLandPermissions(UUID landId, MemberPermissions permissions) throws StorageException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement("UPDATE lands SET member_build = ?, member_containers = ?, member_entities = ? WHERE id = ?")) {
            statement.setBoolean(1, permissions.build()); statement.setBoolean(2, permissions.containers()); statement.setBoolean(3, permissions.entities()); statement.setString(4, landId.toString()); statement.executeUpdate();
        } catch (SQLException exception) { throw new StorageException("Could not update land member permissions", exception); }
    }

    private static void ensureLandColumns(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            Set<String> existing = new HashSet<>();
            try (ResultSet columns = statement.executeQuery("PRAGMA table_info(lands)")) {
                while (columns.next()) existing.add(columns.getString("name").toLowerCase(Locale.ROOT));
            }
            for (String column : List.of("member_build", "member_containers", "member_entities", "member_pvp",
                    "allow_hostile_mob_kills", "allow_passive_mob_kills", "allow_hostile_mob_spawns",
                    "allow_doors", "allow_interactions")) {
                if (!existing.contains(column)) {
                    int defaultValue = column.equals("member_pvp") ? 0 : 1;
                    statement.execute("ALTER TABLE lands ADD COLUMN " + column + " INTEGER NOT NULL DEFAULT " + defaultValue);
                }
            }
        }
    }

    private static void bindProtectionSettings(PreparedStatement statement, LandProtectionSettings settings, int offset) throws SQLException {
        statement.setBoolean(offset, settings.memberPvp());
        statement.setBoolean(offset + 1, settings.hostileMobKills());
        statement.setBoolean(offset + 2, settings.passiveMobKills());
        statement.setBoolean(offset + 3, settings.hostileMobSpawns());
        statement.setBoolean(offset + 4, settings.doors());
        statement.setBoolean(offset + 5, settings.interactions());
    }

    private static void bindLand(PreparedStatement statement, Land land) throws SQLException {
        statement.setString(1, land.id().toString());
        statement.setString(2, land.ownerId().toString());
        statement.setString(3, land.name());
        statement.setLong(4, land.createdAt().toEpochMilli());
        statement.setBoolean(5, land.memberPermissions().build());
        statement.setBoolean(6, land.memberPermissions().containers());
        statement.setBoolean(7, land.memberPermissions().entities());
        bindProtectionSettings(statement, land.protectionSettings(), 8);
    }

    @Override
    public void updateFeatures(io.github.devkruidenier.landward.model.LandFeatures features) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                io.github.devkruidenier.landward.storage.FeatureStorage.delete(connection, features.landId());
                io.github.devkruidenier.landward.storage.FeatureStorage.insert(connection, features);
                connection.commit();
            } catch (SQLException exception) { connection.rollback(); throw exception; }
        } catch (SQLException exception) { throw new StorageException("Could not save land features", exception); }
    }


    @Override
    public void insertLandWithFeatures(Land land, ClaimedChunk claim, io.github.devkruidenier.landward.model.LandFeatures features, boolean admin) throws StorageException {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                insertLand(connection, land); insertClaim(connection, claim);
                if (admin) try (var statement = connection.prepareStatement("INSERT INTO admin_lands(land_id) VALUES (?)")) {
                    statement.setString(1, land.id().toString()); statement.executeUpdate();
                }
                io.github.devkruidenier.landward.storage.FeatureStorage.insert(connection, features);
                connection.commit();
            } catch (SQLException exception) { connection.rollback(); throw exception; }
        } catch (SQLException exception) { throw new StorageException("Could not atomically create land with features", exception); }
    }
}
