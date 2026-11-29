package io.github.devkruidenier.landward.packaging;

import io.github.devkruidenier.landward.model.*;
import io.github.devkruidenier.landward.storage.*;
import io.github.devkruidenier.landward.storage.migration.StorageMigrationService;
import io.github.devkruidenier.landward.storage.mysql.MySqlLandStorage;
import io.github.devkruidenier.landward.storage.sqlite.SqliteLandStorage;

import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.jar.JarFile;

/** Runs with the distributable and explicitly modelled server JDBC/SLF4J libraries. */
public final class PackagedStorageFixture {
    public static void main(String[] args) throws Exception {
        Path artifact = Path.of(args[0]);
        check(Files.size(artifact) < 15_000_000L, "Universal JAR exceeds the conservative Hangar upload budget");
        Path directory = Files.createTempDirectory(Files.createDirectories(Path.of(args[2])), "probe-");
        verifyArchive(artifact, Path.of(args[1]));
        for (String name : List.of("io.github.devkruidenier.landward.libs.hikari.HikariDataSource",
                "net.kyori.adventure.text.Component")) {
            Class<?> type = Class.forName(name);
            check(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).equals(artifact),
                    "Dependency escaped packaged JAR: " + name);
        }
        for (String name : List.of("org.sqlite.JDBC", "com.mysql.cj.jdbc.Driver")) {
            Class<?> type = Class.forName(name);
            check(!Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).equals(artifact),
                    "Driver must come from the server: " + name);
            System.out.println("Server driver: " + name + " " + type.getPackage().getImplementationVersion());
        }
        Set<String> drivers = new HashSet<>();
        ServiceLoader.load(Driver.class).forEach(driver -> drivers.add(driver.getClass().getName()));
        check(drivers.containsAll(Set.of("org.sqlite.JDBC", "com.mysql.cj.jdbc.Driver")),
                "Missing JDBC ServiceLoader provider: " + drivers);
        // No Class.forName is necessary to register either JDBC driver.
        check(DriverManager.getDriver("jdbc:mysql://localhost/test").getClass().getName().equals("com.mysql.cj.jdbc.Driver"),
                "MySQL driver discovery failed");
        Path database = directory.resolve("source.db");
        StorageSnapshot expected = snapshot();
        try (SqliteLandStorage sqlite = new SqliteLandStorage(database)) {
            sqlite.initialize();
            sqlite.importSnapshotAtomically(expected);
            equal(expected, sqlite.load());
            verifyPermissionPersistence(sqlite);
            sqlite.updateLandName(expected.lands().getFirst().id(), "Rotterdam");
            check(sqlite.load().lands().stream().anyMatch(land -> land.name().equals("Rotterdam")), "Rename failed");
            expected = sqlite.load();
        }
        try (SqliteLandStorage sqlite = new SqliteLandStorage(database)) {
            sqlite.initialize();
            equal(expected, sqlite.load());
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
            check(result.next() && result.getString(1).equals("ok"), "SQLite integrity check failed");
        }
        check(System.getProperty("org.sqlite.lib.path") == null, "Probe must use bundled native extraction");
        System.out.println("PASS packaged SQLite: native extraction, create/import, rename, reopen, integrity");
        if (Boolean.parseBoolean(System.getenv("LANDWARD_MYSQL_INTEGRATION"))) {
            verifyMySql(directory, database, expected);
        } else {
            System.out.println("SKIP live MySQL/MariaDB: LANDWARD_MYSQL_INTEGRATION is not enabled");
        }
        System.out.println("PASS packaged dependency isolation and both JDBC service providers");
    }

    private static void verifyArchive(Path artifact, Path sqliteDependency) throws Exception {
        try (JarFile jar = new JarFile(artifact.toFile())) {
            Set<String> names = new HashSet<>();
            for (var entry : jar.stream().toList()) {
                check(names.add(entry.getName()), "Duplicate ZIP entry: " + entry.getName());
                check(!entry.getName().contains("PackagedStorageFixture"), "Test fixture shipped in release");
                if(entry.getName().startsWith("io/github/devkruidenier/landward/") && !entry.getName().contains("/libs/") && entry.getName().endsWith(".class")) {
                    String constants=new String(jar.getInputStream(entry).readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1);
                    check(!constants.contains("net/md_5/"),"Hard Spigot chat dependency: "+entry.getName());
                }
            }
            check(Path.of(Class.forName("org.sqlite.JDBC").getProtectionDomain().getCodeSource().getLocation().toURI())
                    .equals(sqliteDependency), "Wrong simulated server SQLite dependency");
            check(names.stream().noneMatch(n -> n.startsWith("org/sqlite/") || n.startsWith("com/mysql/")),
                    "Server JDBC libraries must not be duplicated in the plugin");
            for (String resource : List.of("plugin.yml", "config.yml", "META-INF/LICENSE-LandWard.txt",
                    "META-INF/THIRD_PARTY_NOTICES.md")) {
                check(names.contains(resource), "Missing metadata/license: " + resource);
            }
            check(names.stream().filter(n -> n.startsWith("lang/") && n.endsWith(".yml")).count()
                            == io.github.devkruidenier.landward.locale.LocaleCatalog.LOCALES.size(),
                    "A language catalog is missing");
            for (String locale : io.github.devkruidenier.landward.locale.LocaleCatalog.LOCALES)
                check(names.contains("lang/" + locale + ".yml"), "Missing language: " + locale);
            for (String prefix : List.of("com/mysql/cj/xdevapi/", "com/mysql/cj/protocol/x/", "com/mysql/cj/x/protobuf/")) {
                check(names.stream().noneMatch(n -> n.startsWith(prefix)), "Unused X API retained: " + prefix);
            }
            for (String type : List.of("com/mysql/cj/protocol/ExportControlled.class",
                    "com/mysql/cj/CharsetMapping.class", "com/mysql/cj/protocol/a/authentication/CachingSha2PasswordPlugin.class",
                    "com/mysql/cj/protocol/a/authentication/MysqlNativePasswordPlugin.class")) {
                Class.forName(type.replace('/', '.').replace(".class", ""));
            }
            System.out.println("PASS archive: no duplicate server drivers; languages, JDBC security classes and notices available");
        }
    }

    private static void verifyMySql(Path directory, Path database, StorageSnapshot expected) throws Exception {
        String url = "jdbc:mysql://" + env("LANDWARD_MYSQL_HOST", "127.0.0.1") + ":"
                + env("LANDWARD_MYSQL_PORT", "3306") + "/" + required("LANDWARD_MYSQL_DATABASE")
                + "?useSSL=" + env("LANDWARD_MYSQL_SSL", "false");
        UUID legacyLand = null;
        try (Connection connection = DriverManager.getConnection(url, required("LANDWARD_MYSQL_USER"), required("LANDWARD_MYSQL_PASSWORD"));
             ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(), null, "lands", null)) {
            if (!tables.next()) {
                // A fresh dedicated test database exercises the actual old-schema
                // upgrade and verifies that its existing data survives the DDL.
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE lands (id CHAR(36) PRIMARY KEY, owner_uuid CHAR(36) NOT NULL UNIQUE, "
                            + "name VARCHAR(64) NOT NULL UNIQUE, created_at BIGINT NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
                }
                legacyLand = UUID.randomUUID();
                try (var insert = connection.prepareStatement("INSERT INTO lands VALUES (?, ?, ?, ?)")) {
                    insert.setString(1, legacyLand.toString()); insert.setString(2, UUID.randomUUID().toString());
                    insert.setString(3, "Legacy land"); insert.setLong(4, 1700000000000L); insert.executeUpdate();
                }
            }
        }
        if (Boolean.parseBoolean(env("LANDWARD_MYSQL_SSL", "false"))) {
            try (Connection connection = DriverManager.getConnection(url, required("LANDWARD_MYSQL_USER"), required("LANDWARD_MYSQL_PASSWORD"));
                 Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
                check(result.next() && !result.getString(2).isBlank(), "TLS was requested but is not active");
            }
            System.out.println("PASS packaged JDBC TLS negotiation");
        }
        try (MySqlLandStorage mysql = new MySqlLandStorage(env("LANDWARD_MYSQL_HOST", "127.0.0.1"),
                Integer.parseInt(env("LANDWARD_MYSQL_PORT", "3306")), required("LANDWARD_MYSQL_DATABASE"),
                required("LANDWARD_MYSQL_USER"), required("LANDWARD_MYSQL_PASSWORD"),
                Boolean.parseBoolean(env("LANDWARD_MYSQL_SSL", "false")), 2);
             SqliteLandStorage source = new SqliteLandStorage(database);
             SqliteLandStorage returned = new SqliteLandStorage(directory.resolve("returned.db"))) {
            mysql.initialize();
            if (legacyLand != null) {
                UUID id = legacyLand;
                Land upgraded = mysql.load().lands().stream().filter(land -> land.id().equals(id)).findFirst().orElseThrow();
                check(upgraded.name().equals("Legacy land") && upgraded.memberPermissions().equals(MemberPermissions.FULL)
                        && upgraded.protectionSettings().equals(LandProtectionSettings.DEFAULT), "Legacy schema upgrade lost data/defaults");
                mysql.deleteLand(legacyLand);
                System.out.println("PASS legacy SQL schema upgrade with existing land retained");
            }
            var before = mysql.load();
            check(before.lands().isEmpty() && before.claims().isEmpty() && before.members().isEmpty(),
                    "Use a dedicated EMPTY integration database; existing data will never be cleared");
            StorageMigrationService migration = new StorageMigrationService(directory.resolve("backups"));
            migration.migrate(source, mysql);
            equal(expected, mysql.load());
            verifyPermissionPersistence(mysql);
            // Retry a completed import without clearing or rewriting the target.
            migration.migrate(source, mysql);
            equal(expected, mysql.load());
            mysql.updateLandName(expected.lands().getFirst().id(), "Utrecht");
            check(mysql.load().lands().stream().anyMatch(land -> land.name().equals("Utrecht")), "Pooled JDBC rename failed");
            migration.migrate(mysql, returned);
            equal(mysql.load(), returned.load());
            var originalLock=mysql.load().protections().getFirst();
            var collision=new io.github.devkruidenier.landward.blockprotection.BlockProtection(UUID.randomUUID(),originalLock.landId(),originalLock.owner(),originalLock.material(),originalLock.blocks(),Set.of(),1,0);
            boolean rolledBack=false;
            try { mysql.writeBlockProtections(List.of(collision),List.of(),List.of(),List.of()); } catch(StorageException duplicate) { rolledBack=true; }
            check(rolledBack,"SQL duplicate protected position must fail atomically");
            equal(returned.load(),mysql.load());
            var manager=new io.github.devkruidenier.landward.claim.LandManager(mysql);manager.load();
            var owned=manager.playerLands().getFirst();var member=manager.members(owned.id()).getFirst().playerId();
            var location=new io.github.devkruidenier.landward.blockprotection.BlockKey(originalLock.blocks().getFirst().world(),-509,80,-143);
            var placed=new io.github.devkruidenier.landward.blockprotection.BlockPlacement(location,owned.id(),member,"BARREL",UUID.randomUUID());manager.recordPlacement(placed);
            var personal=manager.protect(new io.github.devkruidenier.landward.blockprotection.ProtectionActor(member,true,true,true,false),owned.id(),"BARREL",List.of(location),Map.of(location,placed.generation()),-1);
            manager.sharePersonal(new io.github.devkruidenier.landward.blockprotection.ProtectionActor(member,true,true,true,false),personal.id(),0,Set.of(owned.ownerId()));
            manager.removeMember(owned.ownerId(),member);
            check(mysql.load().protections().size()==1 && mysql.load().protections().getFirst().shared().isEmpty(),"SQL member cleanup retains other locks and removes shares");
            manager.transferOwnership(owned.id(),UUID.randomUUID());
            check(mysql.load().protections().isEmpty() && mysql.load().placements().isEmpty(),"SQL transfer cleans former-owner locks and generations");
            mysql.clearSnapshotAtomically();
            check(mysql.load().lands().isEmpty(), "Integration cleanup failed");
        }
        System.out.println("PASS packaged MySQL/MariaDB: pooling, schema, UTF-8, SQLite -> MySQL -> SQLite migration");
    }

    private static void verifyPermissionPersistence(io.github.devkruidenier.landward.storage.LandStorage storage)
            throws Exception {
        var original = storage.load();
        var manager = new io.github.devkruidenier.landward.claim.LandManager(storage);
        manager.load();
        var lock = original.protections().getFirst();
        var land = manager.land(lock.landId()).orElseThrow();
        var sharedMember = lock.shared().iterator().next();
        boolean configured = manager.permissions(sharedMember, land.id()).containers();
        for (boolean allowed : new boolean[] { true, false, configured }) {
            manager.updateMemberPermission(land.ownerId(), sharedMember,
                    MemberPermissions.Permission.CONTAINERS, allowed);
            var reloaded = new io.github.devkruidenier.landward.claim.LandManager(storage);
            reloaded.load();
            check(reloaded.permissions(sharedMember, land.id()).containers() == allowed,
                    "Container permission change did not persist");
            check(lock.equals(reloaded.personalProtections().get(lock.id())),
                    "Container permission change modified the persisted lock or sharing");
        }
        equal(original, storage.load());
        System.out.println("PASS " + storage.type() + ": container revocation and restoration preserve stored locks and sharing");
    }

    private static StorageSnapshot snapshot() {
        UUID playerLand = UUID.randomUUID(); UUID adminLand = UUID.randomUUID(); UUID world = UUID.randomUUID();
        Instant now = Instant.ofEpochMilli(System.currentTimeMillis());
        var base = new StorageSnapshot(List.of(
                new Land(playerLand, UUID.randomUUID(), "Amsterdam", now, MemberPermissions.FULL, LandProtectionSettings.DEFAULT),
                new Land(adminLand, UUID.randomUUID(), "Veilige Zone Één", now, MemberPermissions.FULL, LandProtectionSettings.DEFAULT)),
                List.of(new ClaimedChunk(new ChunkPosition(world, -32, -9), playerLand),
                        new ClaimedChunk(new ChunkPosition(world, -31, -9), playerLand),
                        new ClaimedChunk(new ChunkPosition(world, 0, 0), adminLand)),
                List.of(new LandMember(playerLand, UUID.randomUUID(), new MemberPermissions(true, false, true))), List.of(adminLand),
                List.of(new io.github.devkruidenier.landward.model.LandFeatures(playerLand,
                        io.github.devkruidenier.landward.model.EnvironmentSettings.defaults(false),
                        List.of(new io.github.devkruidenier.landward.model.LandWarp(UUID.randomUUID(), "Thuis Één", world,
                                -500.123456789, 81.5, -130.987654321, 137.54298F, -22.513847F),
                                new io.github.devkruidenier.landward.model.LandWarp(UUID.randomUUID(), "Buiten", world,
                                        -490.46875, 83.8125, -130.25, -179.99998F, 0.10000001F))),
                        new io.github.devkruidenier.landward.model.LandFeatures(adminLand,
                                io.github.devkruidenier.landward.model.EnvironmentSettings.defaults(true), List.of())));
        var first=base.lands().getFirst(); var a=new io.github.devkruidenier.landward.blockprotection.BlockKey(world,-511,80,-143);
        var b=new io.github.devkruidenier.landward.blockprotection.BlockKey(world,-510,80,-143);
        var lock=new io.github.devkruidenier.landward.blockprotection.BlockProtection(UUID.randomUUID(),playerLand,first.ownerId(),"CHEST",List.of(a,b),Set.of(base.members().getFirst().playerId()),now.toEpochMilli(),3);
        var placements=new java.util.ArrayList<>(List.of(a,b).stream().map(k->new io.github.devkruidenier.landward.blockprotection.BlockPlacement(k,playerLand,first.ownerId(),"CHEST",UUID.randomUUID())).toList());
        placements.add(new io.github.devkruidenier.landward.blockprotection.BlockPlacement(new io.github.devkruidenier.landward.blockprotection.BlockKey(world,-511,79,-143),playerLand,first.ownerId(),"HOPPER",UUID.randomUUID()));
        return new StorageSnapshot(base.lands(),base.claims(),base.members(),base.adminLandIds(),base.features(),List.of(lock),placements);
    }

    private static void equal(StorageSnapshot expected, StorageSnapshot actual) {
        check(Set.copyOf(expected.lands()).equals(Set.copyOf(actual.lands())), "Land persistence mismatch");
        check(Set.copyOf(expected.claims()).equals(Set.copyOf(actual.claims())), "Chunk persistence mismatch");
        check(Set.copyOf(expected.members()).equals(Set.copyOf(actual.members())), "Member persistence mismatch");
        check(Set.copyOf(expected.adminLandIds()).equals(Set.copyOf(actual.adminLandIds())), "Safe Zone persistence mismatch");
        check(Set.copyOf(expected.protections()).equals(Set.copyOf(actual.protections())), "Personal locks mismatch");
        check(Set.copyOf(expected.placements()).equals(Set.copyOf(actual.placements())), "Block ownership generations mismatch");
        check(Set.copyOf(expected.features()).equals(Set.copyOf(actual.features())), "Environment/warp persistence mismatch");
    }
    private static String env(String key, String fallback) { return System.getenv().getOrDefault(key, fallback); }
    private static String required(String key) { String value = System.getenv(key); check(value != null && !value.isBlank(), "Missing " + key); return value; }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
