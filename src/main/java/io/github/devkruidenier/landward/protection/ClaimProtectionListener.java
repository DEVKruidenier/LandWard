package io.github.devkruidenier.landward.protection;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.model.SafeZoneProfile.Rule;
import io.github.devkruidenier.landward.admin.AdminBypassService;
import io.github.devkruidenier.landward.combat.CombatTagService;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.Land;
import io.github.devkruidenier.landward.model.LandType;
import io.github.devkruidenier.landward.model.MemberPermissions;
import io.github.devkruidenier.landward.model.LandProtectionSettings;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Animals;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class ClaimProtectionListener implements Listener {

    private final LandWardPlugin plugin;
    private final LandManager landManager;
    private final CombatTagService combatTags;
    private final AdminBypassService adminBypasses;
    private final ClaimBlockAccess blockAccess;

    public ClaimProtectionListener(LandWardPlugin plugin, LandManager landManager, CombatTagService combatTags, AdminBypassService adminBypasses) {
        this.plugin = plugin;
        this.landManager = landManager;
        this.combatTags = combatTags;
        this.adminBypasses = adminBypasses;
        this.blockAccess = new ClaimBlockAccess(plugin, landManager);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBlockBreak(BlockBreakEvent event) {
        denyIfNeeded(event.getPlayer(), event.getBlock().getLocation(), MemberPermissions.Permission.BUILD, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBlockPlace(BlockPlaceEvent event) {
        denyIfNeeded(event.getPlayer(), event.getBlockPlaced().getLocation(), MemberPermissions.Permission.BUILD, event::setCancelled);
    }

    /** Flint & steel and fire charges ignite an air block, not a normal BlockPlaceEvent block. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBlockIgnite(BlockIgniteEvent event) {
        if (deniedEnvironment(event.getBlock().getLocation(), io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.FIRE_SPREAD)
                || event.getIgnitingBlock() != null && !sameProtectionDomain(event.getIgnitingBlock().getLocation(), event.getBlock().getLocation())) {
            event.setCancelled(true); return;
        }
        Player player = event.getPlayer();
        if (player != null) {
            denyIfNeeded(player, event.getBlock().getLocation(), MemberPermissions.Permission.BUILD, event::setCancelled);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        boolean spawningEntity = event.getItem() != null && event.getItem().getType().name().endsWith("_SPAWN_EGG");
        if (spawningEntity) {
            denyIfNeeded(
                    event.getPlayer(),
                    clicked == null ? event.getPlayer().getLocation() : clicked.getLocation(),
                    MemberPermissions.Permission.ENTITIES,
                    event::setCancelled
            );
        }
        if (clicked != null && !event.isCancelled()) {
            landAt(clicked.getLocation()).ifPresent(land -> {
                var target = ClaimBlockAccess.target(clicked);
                if ((!spawningEntity || target != ClaimBlockAccess.Target.BUILD)
                        && !blockAccess.allowed(event.getPlayer(), land, target)) {
                    deny(event.getPlayer(), land, event::setCancelled);
                }
            });
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        // The clicked block can be outside a claim while the liquid is placed in its
        // neighbouring block inside one. Always protect the actual destination.
        Block destination = event.getBlockClicked().getRelative(event.getBlockFace());
        denyIfNeeded(event.getPlayer(), destination.getLocation(), MemberPermissions.Permission.BUILD, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBucketFill(PlayerBucketFillEvent event) {
        denyIfNeeded(event.getPlayer(), event.getBlockClicked().getLocation(), MemberPermissions.Permission.BUILD, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEntityPlace(EntityPlaceEvent event) {
        denyIfNeeded(event.getPlayer(), event.getBlock().getLocation(), MemberPermissions.Permission.ENTITIES, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onHangingPlace(HangingPlaceEvent event) {
        denyIfNeeded(event.getPlayer(), event.getBlock().getLocation(), MemberPermissions.Permission.ENTITIES, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        denyIfNeeded(event.getPlayer(), event.getRightClicked().getLocation(), MemberPermissions.Permission.ENTITIES, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        denyIfNeeded(event.getPlayer(), event.getRightClicked().getLocation(), MemberPermissions.Permission.ENTITIES, event::setCancelled);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) {
            handleEntityDamage(player, event.getEntity(), event.getEntity().getLocation(), event::setCancelled);
        } else if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player player) {
            handleEntityDamage(player, event.getEntity(), event.getEntity().getLocation(), event::setCancelled);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        Optional<Land> land = landAt(event.getLocation());
        if (land.isPresent() && landManager.typeOf(land.get()) == LandType.ADMIN
                && event.getEntity() instanceof Enemy
                && !plugin.safeZoneAllows(land.get().id(), Rule.HOSTILE_MOB_SPAWNS)) {
            event.setCancelled(true);
        }
        if (land.isPresent() && landManager.typeOf(land.get()) == LandType.PLAYER
                && event.getEntity() instanceof Enemy
                && !land.get().protectionSettings().hostileMobSpawns()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onFluidFlow(BlockFromToEvent event) {
        var rule = switch (event.getBlock().getType()) {
            case LAVA -> io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.LAVA_FLOW;
            case WATER -> io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.WATER_FLOW;
            default -> null; // For example, dragon-egg movement is not water flow.
        };
        if (!sameProtectionDomain(event.getBlock().getLocation(), event.getToBlock().getLocation())
                || rule != null && deniedEnvironment(event.getToBlock().getLocation(), rule)) {
            event.setCancelled(true);
        }
    }

    /** Stops fire (and similar spreading blocks) crossing a claim boundary in either direction. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBlockSpread(BlockSpreadEvent event) {
        boolean fire = event.getSource().getType() == org.bukkit.Material.FIRE || event.getSource().getType() == org.bukkit.Material.SOUL_FIRE;
        if (!sameProtectionDomain(event.getSource().getLocation(), event.getBlock().getLocation())
                || fire && deniedEnvironment(event.getBlock().getLocation(), io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.FIRE_SPREAD)) {
            event.setCancelled(true);
        }
    }

    /** Covers an existing fire source attempting to burn a protected block across a boundary. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBlockBurn(BlockBurnEvent event) {
        Block source = event.getIgnitingBlock();
        if (deniedEnvironment(event.getBlock().getLocation(), io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.FIRE_SPREAD)
                || source != null && !sameProtectionDomain(source.getLocation(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!pistonMovementAllowed(event.getBlocks(), event.getDirection().getModX(), event.getDirection().getModY(), event.getDirection().getModZ())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!pistonMovementAllowed(event.getBlocks(), event.getDirection().getModX(), event.getDirection().getModY(), event.getDirection().getModZ())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEntityExplode(EntityExplodeEvent event) {
        var type = event.getEntityType();
        var rule = type == org.bukkit.entity.EntityType.TNT || type == org.bukkit.entity.EntityType.TNT_MINECART
                ? io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.TNT_BLOCK_DAMAGE
                : io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.OTHER_EXPLOSION_BLOCK_DAMAGE;
        event.blockList().removeIf(block -> deniedEnvironment(block.getLocation(), rule));
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(block -> deniedEnvironment(block.getLocation(), io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.OTHER_EXPLOSION_BLOCK_DAMAGE));
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        boolean denied;
        if (event.getEntity() instanceof org.bukkit.entity.Mob) {
            denied = deniedEnvironment(event.getBlock().getLocation(), io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.MOB_BLOCK_CHANGES);
        } else if (event.getEntity() instanceof Player player) {
            Optional<Land> land = landAt(event.getBlock().getLocation());
            if (land.isPresent() && !allowed(player, land.get(), MemberPermissions.Permission.BUILD)) {
                deny(player, land.get(), event::setCancelled);
                return;
            }
            denied = false;
        } else {
            denied = landAt(event.getBlock().getLocation()).isPresent();
        }
        if (denied) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEntityBlockForm(EntityBlockFormEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.Mob
                && deniedEnvironment(event.getBlock().getLocation(), io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.MOB_BLOCK_CHANGES)) {
            event.setCancelled(true);
        } else if (event.getEntity() instanceof Player player) {
            Optional<Land> land = landAt(event.getBlock().getLocation());
            if (land.isPresent() && !allowed(player, land.get(), MemberPermissions.Permission.BUILD)) {
                deny(player, land.get(), event::setCancelled);
            }
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onEnvironmentalDamage(org.bukkit.event.entity.EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        var rule = switch (event.getCause()) {
            case FALL -> io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.FALL_DAMAGE;
            case FIRE, FIRE_TICK -> io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.FIRE_PLAYER_DAMAGE;
            case LAVA -> io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.LAVA_PLAYER_DAMAGE;
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION -> io.github.devkruidenier.landward.model.EnvironmentSettings.Rule.EXPLOSION_PLAYER_DAMAGE;
            default -> null;
        };
        if (rule != null && deniedEnvironment(player.getLocation(), rule)) event.setCancelled(true);
    }

    private boolean deniedEnvironment(Location location, io.github.devkruidenier.landward.model.EnvironmentSettings.Rule rule) {
        var world = location.getWorld();
        return world != null && plugin.isLandWorld(world) && !landManager.environmentAllows(position(location), rule);
    }

    private void denyIfNeeded(
            Player player,
            Location location,
            MemberPermissions.Permission permission,
            java.util.function.Consumer<Boolean> cancellation
    ) {
        Optional<Land> land = landAt(location);
        if (land.isEmpty() || allowed(player, land.get(), permission)) {
            return;
        }

        deny(player, land.get(), cancellation);
    }

    private void deny(Player player, Land land, java.util.function.Consumer<Boolean> cancellation) {
        cancellation.accept(true);
        blockAccess.tellDenied(player, land);
    }

    private boolean allowed(Player player, Land land, MemberPermissions.Permission permission) {
        if (hasBypass(player)) {
            return true;
        }
        MemberPermissions permissions = landManager.permissions(player.getUniqueId(), land.id());
        if (landManager.typeOf(land) == LandType.ADMIN) {
            return SafeZoneAccess.allowed(permission, permissions,
                    plugin.safeZoneAllows(land.id(), Rule.BUILD),
                    plugin.safeZoneAllows(land.id(), Rule.CONTAINERS),
                    plugin.safeZoneAllows(land.id(), Rule.ENTITIES));
        }
        return switch (permission) {
            case BUILD -> permissions.build();
            case CONTAINERS -> permissions.containers();
            case ENTITIES -> permissions.entities();
        };
    }

    private boolean adminDamageAllowed(Player player, org.bukkit.entity.Entity target, Land land) {
        var type = switch (target) {
            case Player ignored -> SafeZoneAccess.DamageTarget.PLAYER;
            case Enemy ignored -> SafeZoneAccess.DamageTarget.HOSTILE_MOB;
            case Animals ignored -> SafeZoneAccess.DamageTarget.PASSIVE_MOB;
            default -> SafeZoneAccess.DamageTarget.OTHER_ENTITY;
        };
        boolean publicAllowed = switch (type) {
            case PLAYER -> plugin.safeZoneAllows(land.id(), Rule.PVP);
            case HOSTILE_MOB -> plugin.safeZoneAllows(land.id(), Rule.HOSTILE_MOB_KILLS);
            case PASSIVE_MOB -> plugin.safeZoneAllows(land.id(), Rule.PASSIVE_MOB_KILLS);
            case OTHER_ENTITY -> plugin.safeZoneAllows(land.id(), Rule.ENTITIES);
        };
        return SafeZoneAccess.damageAllowed(type, landManager.permissions(player.getUniqueId(), land.id()), publicAllowed);
    }

    private void handleEntityDamage(Player player, org.bukkit.entity.Entity target, Location location, java.util.function.Consumer<Boolean> cancellation) {
        Optional<Land> optionalLand = landAt(location);
        if (optionalLand.isEmpty()) return;
        Land land = optionalLand.get();
        boolean administrative = landManager.typeOf(land) == LandType.ADMIN;
        boolean bypass = hasBypass(player);
        if (target instanceof Player victim) {
            boolean localPvp = bypass || (administrative
                    ? adminDamageAllowed(player, target, land) || combatTags.mayFightInClaim(player, victim)
                    : playerLandPvpAllowed(player, victim, land));
            if (!localPvp || !plugin.pvpAllowed(location)) deny(player, land, cancellation);
        } else if (!bypass && !(administrative
                ? adminDamageAllowed(player, target, land) : playerLandMobDamageAllowed(player, target, land))) {
            deny(player, land, cancellation);
        }
    }

    private boolean hasBypass(Player player) {
        // A projectile can hit in a Folia region different from its shooter's region.
        return (!plugin.scheduler().folia() || plugin.scheduler().owns(player)) && adminBypasses.isEnabled(player);
    }

    private boolean playerLandPvpAllowed(Player attacker, Player victim, Land land) {
        return PlayerClaimInteractionAccess.pvpAllowed(land,
                landManager.personalMember(land.id(), attacker.getUniqueId()),
                landManager.personalMember(land.id(), victim.getUniqueId()));
    }

    private boolean playerLandMobDamageAllowed(Player player, org.bukkit.entity.Entity target, Land land) {
        if (!landManager.permissions(player.getUniqueId(), land.id()).entities()) return false;
        LandProtectionSettings settings = land.protectionSettings();
        if (target instanceof Enemy) return settings.hostileMobKills();
        if (target instanceof Animals) return settings.passiveMobKills();
        return true;
    }

    private boolean pistonMovementAllowed(java.util.List<Block> blocks, int deltaX, int deltaY, int deltaZ) {
        for (Block block : blocks) {
            Location destination = block.getLocation().add(deltaX, deltaY, deltaZ);
            if (!sameProtectionDomain(block.getLocation(), destination)) {
                return false;
            }
        }
        return true;
    }

    private boolean sameProtectionDomain(Location first, Location second) {
        UUID firstLand = landAt(first).map(Land::id).orElse(null);
        UUID secondLand = landAt(second).map(Land::id).orElse(null);
        return Objects.equals(firstLand, secondLand);
    }

    private ChunkPosition position(Location location) {
        return new ChunkPosition(location.getWorld().getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    private Optional<Land> landAt(Location location) {
        if (location.getWorld() == null || !plugin.isLandWorld(location.getWorld())) return Optional.empty();
        return landManager.landAt(position(location));
    }
}
