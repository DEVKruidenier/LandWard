package io.github.devkruidenier.landward.protection;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.Land;
import io.github.devkruidenier.landward.model.MemberPermissions;
import java.util.Map;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;

/** Evaluates ordinary land rights independently of personal lock ownership and bypasses. */
public final class ClaimBlockAccess {
    public enum Target { BUILD, CONTAINER, DOOR, CONTROL }

    private final LandWardPlugin plugin;
    private final LandManager lands;

    public ClaimBlockAccess(LandWardPlugin plugin, LandManager lands) {
        this.plugin = plugin;
        this.lands = lands;
    }

    public static Target target(Block block) {
        Material type = block.getType();
        if (Tag.DOORS.isTagged(type) || Tag.TRAPDOORS.isTagged(type) || Tag.FENCE_GATES.isTagged(type)) {
            return Target.DOOR;
        }
        if (Tag.SIGNS.isTagged(type) || Tag.BUTTONS.isTagged(type)
                || type.name().endsWith("_PRESSURE_PLATE") || type == Material.LEVER) {
            return Target.CONTROL;
        }
        return type == Material.ENDER_CHEST || block.getState() instanceof InventoryHolder
                ? Target.CONTAINER : Target.BUILD;
    }

    public Land denied(Player player, ChunkPosition position, Target target) {
        World world = plugin.getServer().getWorld(position.worldId());
        if (world == null || !plugin.isLandWorld(world)) return null;
        Land land = lands.landAt(position).orElse(null);
        return land != null && !allowed(player, land, target) ? land : null;
    }

    public boolean allowed(Player player, Land land, Target target) {
        var playerId = player.getUniqueId();
        if (plugin.adminBypasses().isEnabled(playerId)) return true;
        MemberPermissions permissions = lands.permissions(playerId, land.id());
        if (!lands.isAdministrative(land)) {
            return PlayerClaimInteractionAccess.allowed(playerId, land, permissions,
                    lands.personalMember(land.id(), playerId), target);
        }
        return switch (target) {
            case BUILD -> permissions.build()
                    || plugin.getConfig().getBoolean("admin-claims.protection.allow-build", false);
            case CONTAINER -> permissions.containers()
                    || plugin.getConfig().getBoolean("admin-claims.protection.allow-containers", false);
            case DOOR -> !permissions.equals(MemberPermissions.NONE)
                    || plugin.getConfig().getBoolean("admin-claims.protection.allow-doors", false);
            case CONTROL -> !permissions.equals(MemberPermissions.NONE)
                    || plugin.getConfig().getBoolean("admin-claims.protection.allow-interactions", false);
        };
    }

    public void tellDenied(Player player, Land land) {
        plugin.scheduler().player(player, () -> {
            String locale = plugin.localeService().localeFor(player);
            String key = player.hasPermission("landward.bypass") && !plugin.adminBypasses().isEnabled(player.getUniqueId())
                    ? "protection.denied-bypass" : "protection.denied";
            String message = plugin.localeService().message(locale, key, Map.of("name", land.name()));
            plugin.messages().actionbar(player, ChatColor.RED + message);
        });
    }

}
