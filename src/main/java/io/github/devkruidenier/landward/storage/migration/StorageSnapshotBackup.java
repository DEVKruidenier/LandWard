package io.github.devkruidenier.landward.storage.migration;

import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.ClaimedChunk;
import io.github.devkruidenier.landward.model.Land;
import io.github.devkruidenier.landward.model.LandMember;
import io.github.devkruidenier.landward.model.MemberPermissions;
import io.github.devkruidenier.landward.model.LandProtectionSettings;
import io.github.devkruidenier.landward.storage.StorageException;
import io.github.devkruidenier.landward.storage.StorageSnapshot;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Versioned, lossless backup format used before every storage migration. */
public final class StorageSnapshotBackup {
    private static final String MAGIC = "LANDWARD-BACKUP";
    private static final int VERSION = 6;

    public void write(Path file, StorageSnapshot snapshot) throws StorageException {
        try {
            Files.createDirectories(file.getParent());
            try (DataOutputStream output = new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)))) {
                output.writeUTF(MAGIC);
                output.writeInt(VERSION);
                writeLands(output, snapshot.lands());
                writeClaims(output, snapshot.claims());
                writeMembers(output, snapshot.members());
                output.writeInt(snapshot.adminLandIds().size());
                for (UUID id : snapshot.adminLandIds()) writeUuid(output, id);
                output.writeInt(snapshot.features().size());
                for (var features : snapshot.features()) {
                    writeUuid(output, features.landId());
                    for (var rule : io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.values()) output.writeBoolean(features.environment().allows(rule));
                    output.writeInt(features.warps().size());
                    for (var warp : features.warps()) {
                        writeUuid(output, warp.id()); output.writeUTF(warp.name()); writeUuid(output, warp.worldId());
                        output.writeDouble(warp.x()); output.writeDouble(warp.y()); output.writeDouble(warp.z());
                        output.writeFloat(warp.yaw()); output.writeFloat(warp.pitch());
                    }
                    var zone = features.safeZone();
                    output.writeBoolean(zone != null);
                    if (zone != null) {
                        output.writeInt(zone.number());
                        output.writeUTF(zone.customName());
                        for (var rule : io.github.devkruidenier.landward.model.SafeZoneProfile.Rule.values())
                            output.writeBoolean(zone.publicRules().contains(rule));
                    }
                }
                io.github.devkruidenier.landward.blockprotection.ProtectionBackup.write(output, snapshot);
            }
        } catch (IOException exception) { throw new StorageException("Could not write migration backup", exception); }
    }

    public StorageSnapshot read(Path file) throws StorageException {
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (!MAGIC.equals(input.readUTF())) throw new StorageException("Not a LandWard migration backup", null);
            int version = input.readInt();
            if (version < 1 || version > VERSION) throw new StorageException("Unsupported LandWard migration backup version", null);
            List<Land> lands = readLands(input, version);
            List<ClaimedChunk> claims = readClaims(input);
            List<LandMember> members = readMembers(input);
            int adminCount = count(input);
            List<UUID> adminIds = new ArrayList<>(adminCount);
            for (int index = 0; index < adminCount; index++) adminIds.add(readUuid(input));
            var features = new ArrayList<io.github.devkruidenier.landward.model.LandFeatures>();
            if (version >= 4) {
                int featureCount = count(input);
                for (int i = 0; i < featureCount; i++) {
                    UUID land = readUuid(input);
                    var rules = java.util.EnumSet.noneOf(io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.class);
                    for (var rule : io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.values()) if (input.readBoolean()) rules.add(rule);
                    int warpCount = count(input); var warps = new ArrayList<io.github.devkruidenier.landward.model.LandWarp>();
                    for (int w = 0; w < warpCount; w++) warps.add(new io.github.devkruidenier.landward.model.LandWarp(readUuid(input), input.readUTF(), readUuid(input),
                            input.readDouble(), input.readDouble(), input.readDouble(), input.readFloat(), input.readFloat()));
                    io.github.devkruidenier.landward.model.SafeZoneProfile zone = null;
                    if (version >= 6 && input.readBoolean()) {
                        int number = input.readInt();
                        String name = input.readUTF();
                        var access = java.util.EnumSet.noneOf(io.github.devkruidenier.landward.model.SafeZoneProfile.Rule.class);
                        for (var rule : io.github.devkruidenier.landward.model.SafeZoneProfile.Rule.values())
                            if (input.readBoolean()) access.add(rule);
                        zone = new io.github.devkruidenier.landward.model.SafeZoneProfile(number, name, access);
                    }
                    features.add(new io.github.devkruidenier.landward.model.LandFeatures(land, new io.github.devkruidenier.landward.model.EnvironmentSettings(rules), warps, zone));
                }
            }
            var personal = version >= 5 ? io.github.devkruidenier.landward.blockprotection.ProtectionBackup.read(input) : new io.github.devkruidenier.landward.blockprotection.ProtectionBackup.Data(List.of(),List.of());
            if (input.read() != -1) throw new StorageException("Migration backup has trailing data", null);
            return new StorageSnapshot(List.copyOf(lands), List.copyOf(claims), List.copyOf(members), List.copyOf(adminIds), List.copyOf(features), personal.locks(), personal.placements());
        } catch (EOFException exception) { throw new StorageException("Migration backup is incomplete", exception); }
        catch (IOException exception) { throw new StorageException("Could not read migration backup", exception); }
    }

    private void writeLands(DataOutputStream output, List<Land> lands) throws IOException {
        output.writeInt(lands.size());
        for (Land land : lands) { writeUuid(output, land.id()); writeUuid(output, land.ownerId()); output.writeUTF(land.name()); output.writeLong(land.createdAt().toEpochMilli()); output.writeBoolean(land.memberPermissions().build()); output.writeBoolean(land.memberPermissions().containers()); output.writeBoolean(land.memberPermissions().entities()); output.writeBoolean(land.protectionSettings().memberPvp()); output.writeBoolean(land.protectionSettings().hostileMobKills()); output.writeBoolean(land.protectionSettings().passiveMobKills()); output.writeBoolean(land.protectionSettings().hostileMobSpawns()); output.writeBoolean(land.protectionSettings().doors()); output.writeBoolean(land.protectionSettings().interactions()); }
    }
    private List<Land> readLands(DataInputStream input, int version) throws IOException, StorageException {
        int size = count(input); List<Land> lands = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            UUID id = readUuid(input); UUID owner = readUuid(input); String name = input.readUTF(); Instant created = Instant.ofEpochMilli(input.readLong());
            MemberPermissions permissions = version >= 2 ? new MemberPermissions(input.readBoolean(), input.readBoolean(), input.readBoolean()) : MemberPermissions.FULL;
            LandProtectionSettings settings = version >= 3
                    ? new LandProtectionSettings(input.readBoolean(), input.readBoolean(), input.readBoolean(), input.readBoolean(), input.readBoolean(), input.readBoolean())
                    : LandProtectionSettings.DEFAULT;
            lands.add(new Land(id, owner, name, created, permissions, settings));
        }
        return lands;
    }
    private void writeClaims(DataOutputStream output, List<ClaimedChunk> claims) throws IOException {
        output.writeInt(claims.size());
        for (ClaimedChunk claim : claims) { writeUuid(output, claim.position().worldId()); output.writeInt(claim.position().x()); output.writeInt(claim.position().z()); writeUuid(output, claim.landId()); }
    }
    private List<ClaimedChunk> readClaims(DataInputStream input) throws IOException, StorageException {
        int size = count(input); List<ClaimedChunk> claims = new ArrayList<>(size);
        for (int index = 0; index < size; index++) claims.add(new ClaimedChunk(new ChunkPosition(readUuid(input), input.readInt(), input.readInt()), readUuid(input)));
        return claims;
    }
    private void writeMembers(DataOutputStream output, List<LandMember> members) throws IOException {
        output.writeInt(members.size());
        for (LandMember member : members) { writeUuid(output, member.landId()); writeUuid(output, member.playerId()); output.writeBoolean(member.permissions().build()); output.writeBoolean(member.permissions().containers()); output.writeBoolean(member.permissions().entities()); }
    }
    private List<LandMember> readMembers(DataInputStream input) throws IOException, StorageException {
        int size = count(input); List<LandMember> members = new ArrayList<>(size);
        for (int index = 0; index < size; index++) members.add(new LandMember(readUuid(input), readUuid(input), new MemberPermissions(input.readBoolean(), input.readBoolean(), input.readBoolean())));
        return members;
    }
    private int count(DataInputStream input) throws IOException, StorageException {
        int value = input.readInt();
        if (value < 0 || value > 1_000_000) throw new StorageException("Migration backup contains an invalid entry count", null);
        return value;
    }
    private void writeUuid(DataOutputStream output, UUID id) throws IOException { output.writeLong(id.getMostSignificantBits()); output.writeLong(id.getLeastSignificantBits()); }
    private UUID readUuid(DataInputStream input) throws IOException { return new UUID(input.readLong(), input.readLong()); }
}
