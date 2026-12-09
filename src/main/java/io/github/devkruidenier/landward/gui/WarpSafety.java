package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.model.LandWarp;
import io.github.devkruidenier.landward.platform.PlatformScheduler;
import org.bukkit.World;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.util.BoundingBox;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;

/** Each collision query stays in its own chunk's region, including chunk-edge landings. */
final class WarpSafety {
    private static final double MAX_FLOOR_DROP = 1.0;
    private WarpSafety() {}
    private record Part(boolean clear, boolean supported, double floor) {}

    /** An empty result means unsafe geometry. A failed chunk inspection completes exceptionally. */
    static CompletableFuture<OptionalDouble> landingHeight(PlatformScheduler scheduler, World world, LandWarp warp) {
        if (world == null || warp.y() < world.getMinHeight() + 1 || warp.y() + 1.8 >= world.getMaxHeight())
            return CompletableFuture.completedFuture(OptionalDouble.empty());
        return inspectChunks(scheduler, world, warp, warp.y()).thenCompose(parts -> {
            if (safe(parts)) return CompletableFuture.completedFuture(OptionalDouble.of(warp.y()));
            double floor = parts.stream().mapToDouble(Part::floor).max().orElse(Double.NEGATIVE_INFINITY);
            if (floor < world.getMinHeight() + 1 || floor >= warp.y()) {
                return CompletableFuture.completedFuture(OptionalDouble.empty());
            }
            return inspectChunks(scheduler, world, warp, floor).thenApply(landing ->
                    safe(landing) ? OptionalDouble.of(floor) : OptionalDouble.empty());
        });
    }

    private static boolean safe(List<Part> parts) {
        return parts.stream().allMatch(Part::clear) && parts.stream().anyMatch(Part::supported);
    }

    private static CompletableFuture<List<Part>> inspectChunks(PlatformScheduler scheduler, World world, LandWarp warp, double y) {
        var parts = new ArrayList<CompletableFuture<Part>>();
        int minX = (int)Math.floor(warp.x() - .3), maxX = (int)Math.floor(warp.x() + .3);
        int minZ = (int)Math.floor(warp.z() - .3), maxZ = (int)Math.floor(warp.z() + .3);
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
            int left = Math.max(minX, cx * 16), right = Math.min(maxX, cx * 16 + 15);
            int near = Math.max(minZ, cz * 16), far = Math.min(maxZ, cz * 16 + 15);
            parts.add(scheduler.atChunk(world, cx, cz, () -> inspect(world, warp, y, left, right, near, far)));
        }
        return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).thenApply(ignored ->
                parts.stream().map(CompletableFuture::join).toList());
    }
    private static Part inspect(World world, LandWarp warp, double landingY, int left, int right, int near, int far) {
        if (!world.getWorldBorder().isInside(new Location(world, warp.x(), landingY, warp.z()))) {
            return new Part(false, false, Double.NEGATIVE_INFINITY);
        }
        var body = new BoundingBox(warp.x() - .299999, landingY + 1E-7, warp.z() - .299999,
                warp.x() + .299999, landingY + 1.8 - 1E-7, warp.z() + .299999);
        var feet = new BoundingBox(body.getMinX(), landingY - .06, body.getMinZ(), body.getMaxX(), landingY + 1E-7, body.getMaxZ());
        boolean clear = true;
        boolean supported = false;
        double floor = Double.NEGATIVE_INFINITY;
        for (int x = left; x <= right; x++) for (int z = near; z <= far; z++) {
            for (int y = Math.max(world.getMinHeight(), (int)Math.floor(landingY) - 2); y <= (int)Math.floor(body.getMaxY()); y++) {
                var block = world.getBlockAt(x, y, z);
                var cube = new BoundingBox(x, y, z, x + 1, y + 1, z + 1);
                if ((body.overlaps(cube) || feet.overlaps(cube)) && (block.isLiquid() || dangerous(block.getType()))) clear = false;
                for (var shape : block.getCollisionShape().getBoundingBoxes()) {
                    shape.shift(x, y, z);
                    if (shape.overlaps(body)) clear = false;
                    if (shape.overlaps(feet)) supported = true;
                    double top = shape.getMaxY();
                    if (top > floor && top <= landingY && landingY - top <= MAX_FLOOR_DROP
                            && shape.getMinX() < body.getMaxX() && shape.getMaxX() > body.getMinX()
                            && shape.getMinZ() < body.getMaxZ() && shape.getMaxZ() > body.getMinZ()) floor = top;
                }
            }
        }
        return new Part(clear, supported, floor);
    }
    private static boolean dangerous(Material type) {
        if (type.name().equals("BRITTLE_ICE") || type.name().equals("ICICLE")) return true;
        return switch (type) { case FIRE, SOUL_FIRE, LAVA, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, CACTUS,
                SWEET_BERRY_BUSH, POWDER_SNOW, WITHER_ROSE -> true; default -> false; };
    }
}
