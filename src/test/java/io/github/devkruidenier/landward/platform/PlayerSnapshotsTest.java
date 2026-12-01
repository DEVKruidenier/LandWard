package io.github.devkruidenier.landward.platform;

import io.github.devkruidenier.landward.model.ChunkPosition;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerSnapshotsTest {
    @Test
    void recognizesTheSameChunkAndDistinguishesMovementAcrossEitherAxisOrWorld() {
        UUID world = UUID.randomUUID();
        var snapshot = new PlayerSnapshots.Snapshot(new ChunkPosition(world, -3, 5), "nl_NL");

        assertTrue(snapshot.at(world, -3, 5));
        assertFalse(snapshot.at(world, -2, 5));
        assertFalse(snapshot.at(world, -3, 4));
        assertFalse(snapshot.at(UUID.randomUUID(), -3, 5));
    }
}
