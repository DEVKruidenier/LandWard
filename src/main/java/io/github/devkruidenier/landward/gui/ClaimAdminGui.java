package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.MemberPermissions;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.List;
import io.github.devkruidenier.landward.model.SafeZoneProfile.Rule;
import java.util.UUID;

/** Administrator-only entry point for claim moderation and world activation. */
public final class ClaimAdminGui {
    private final LandWardPlugin plugin;
    private final LandManager lands;

    public ClaimAdminGui(LandWardPlugin plugin, LandManager lands) { this.plugin = plugin; this.lands = lands; }

    public void openMain(Player player) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.MAIN, locale, 27, "gui.admin-title");
        Inventory inventory = holder.getInventory();
        inventory.setItem(9, item(Material.FILLED_MAP, plugin.localeService().message(locale, "gui.admin-player-claims-title"), NamedTextColor.AQUA, List.of(plugin.localeService().message(locale, "gui.admin-player-claims-hint"))));
        inventory.setItem(11, item(Material.OBSIDIAN, plugin.localeService().message(locale, "gui.admin-claims-title"), NamedTextColor.LIGHT_PURPLE, List.of(plugin.localeService().message(locale, "gui.admin-claims-hint"))));
        inventory.setItem(13, item(Material.COMPARATOR, plugin.localeService().message(locale, "gui.admin-settings"), NamedTextColor.LIGHT_PURPLE, List.of(plugin.localeService().message(locale, "gui.admin-settings-hint"))));
        inventory.setItem(15, item(Material.CLOCK, plugin.localeService().message(locale, "gui.admin-reload"), NamedTextColor.YELLOW, List.of(plugin.localeService().message(locale, "gui.admin-reload-hint"))));
        inventory.setItem(17, item(Material.GRASS_BLOCK, plugin.localeService().message(locale, "gui.admin-worlds"), NamedTextColor.GREEN, List.of(plugin.localeService().message(locale, "gui.admin-worlds-hint"))));
        inventory.setItem(20, item(Material.HOPPER, plugin.localeService().message(locale, "gui.admin-confirm"), NamedTextColor.RED,
                List.of(plugin.localeService().message(locale, "gui.unclaim-warning"))));
        GuiLayout.open(player, inventory, plugin);
    }

    public void openWorlds(Player player) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.WORLDS, locale, 54, "gui.admin-worlds-title");
        Inventory inventory = holder.getInventory();
        GuiLayout.Entries entries = new GuiLayout.Entries();
        int slot = 0;
        for (World world : Bukkit.getWorlds().stream().sorted(java.util.Comparator.comparing(World::getName, String.CASE_INSENSITIVE_ORDER)).toList()) {

            boolean active = plugin.isLandWorld(world);

            entries.add(() -> item(active ? Material.LIME_DYE : Material.GRAY_DYE,
                    plugin.localeService().message(locale, active ? "gui.admin-world-enabled" : "gui.admin-world-disabled"),
                    active ? NamedTextColor.GREEN : NamedTextColor.RED, List.of(
                    world.getName(),
                    plugin.localeService().message(locale, active ? "gui.admin-world-disable-hint" : "gui.admin-world-enable-hint")
            )), key -> holder.worldsBySlot().put(key, world.getName()), () -> Bukkit.getWorld(world.getUID()) != null);
            slot++;
        }
        inventory.setItem(53, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        entries.open(player, inventory, plugin);
    }

    public void openSafeZones(Player player) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.SAFE_ZONES, locale, 54, "gui.admin-claims-title");
        Inventory inventory = holder.getInventory();
        GuiLayout.Entries entries = new GuiLayout.Entries();
        inventory.setItem(49, zoneButton(locale, Material.LIME_DYE, "gui.safe-zone-create", NamedTextColor.GREEN, "gui.welcome-create-details"));
        var anchors = new java.util.HashMap<UUID, io.github.devkruidenier.landward.model.ChunkPosition>();
        lands.claims().forEach(claim -> anchors.putIfAbsent(claim.landId(), claim.position()));
        for (var zone : lands.safeZones()) {
            var profile = lands.safeZone(zone.id());
            if (profile == null) continue;
            entries.add(() -> {
                var anchor = anchors.get(zone.id());
                var lore = new java.util.ArrayList<String>();
                if (anchor != null) {
                    World world = Bukkit.getWorld(anchor.worldId());
                    lore.add(world == null ? anchor.worldId().toString() : world.getName());
                    lore.add(plugin.localeService().message(locale, "gui.coordinates", java.util.Map.of("x", anchor.x(), "z", anchor.z())));
                }
                lore.add(plugin.localeService().message(locale, "gui.management-claimed-chunks", java.util.Map.of("count", lands.claimCount(zone.id()))));
                return item(SafeZoneColors.forNumber(profile.number()), plugin.safeZoneLabel(zone, locale), NamedTextColor.LIGHT_PURPLE, lore);
            }, key -> holder.landsBySlot().put(key, zone.id()), () -> lands.safeZone(zone.id()) != null);
        }
        inventory.setItem(53, zoneButton(locale, Material.ARROW, "gui.management-back", NamedTextColor.YELLOW));
        entries.open(player, inventory, plugin);
    }

    public void openSafeZone(Player player, UUID zoneId) {
        var zone = zoneId == null ? null : lands.land(zoneId).filter(lands::isAdministrative).orElse(null);
        if (zone == null) { openSafeZones(player); return; }
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = new ClaimAdminHolder(ClaimAdminHolder.Screen.SAFE_ZONE);
        holder.selectedLandId(zoneId);
        Inventory inventory = GuiText.inventory(holder, 27, plugin.safeZoneLabel(zone, locale));
        holder.inventory(inventory);
        inventory.setItem(9, zoneButton(locale, Material.FILLED_MAP, "gui.management-chunk-map", NamedTextColor.AQUA, "gui.management-open-map"));
        inventory.setItem(10, zoneButton(locale, Material.COMPARATOR, "gui.admin-settings", NamedTextColor.LIGHT_PURPLE, "gui.admin-settings-hint"));
        inventory.setItem(11, zoneButton(locale, Material.ENDER_PEARL, "gui.admin-teleport", NamedTextColor.AQUA, "gui.admin-teleport-hint"));
        inventory.setItem(12, zoneButton(locale, Material.PLAYER_HEAD, "gui.management-members", NamedTextColor.AQUA, "gui.admin-members-hint"));
        inventory.setItem(14, zoneButton(locale, Material.NAME_TAG, "gui.management-rename", NamedTextColor.AQUA, "gui.management-rename-hint"));
        inventory.setItem(16, zoneButton(locale, Material.PAPER, "gui.safe-zone-reset-name", NamedTextColor.YELLOW, "gui.admin-default-name"));
        inventory.setItem(17, zoneButton(locale, Material.HOPPER, "gui.admin-confirm", NamedTextColor.RED, "gui.unclaim-warning"));
        inventory.setItem(26, zoneButton(locale, Material.ARROW, "gui.management-back", NamedTextColor.YELLOW));
        GuiLayout.open(player, inventory, plugin);
    }

    private ItemStack zoneButton(String locale, Material material, String key, NamedTextColor color, String... hints) {
        return item(material, plugin.localeService().message(locale, key), color,
                java.util.Arrays.stream(hints).map(hint -> plugin.localeService().message(locale, hint)).toList());
    }

    /** Lists every player-owned land. */
    public void openPlayerClaims(Player player) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.PLAYER_CLAIMS, locale, 54, "gui.admin-player-claims-title");
        Inventory inventory = holder.getInventory();
        GuiLayout.Entries entries = new GuiLayout.Entries();
        int slot = 0;
        for (var land : lands.playerLands()) {


            // A player head can expose an unrelated profile name for an old or
            // manually created UUID. A neutral land icon keeps this list clear.
            entries.add(() -> item(Material.GRASS_BLOCK, land.name(), NamedTextColor.AQUA,
                    List.of(plugin.localeService().message(locale, "gui.admin-player-claim-select", java.util.Map.of(
                            "owner", name(locale, land.ownerId()), "count", lands.claimCount(land.id())
                    )), plugin.localeService().message(locale, "gui.hint-select-land"))), key -> holder.landsBySlot().put(key, land.id()), () -> lands.land(land.id()).isPresent());
            slot++;
        }
        if (slot == 0) inventory.setItem(22, item(Material.GRAY_DYE, plugin.localeService().message(locale, "gui.admin-no-player-claims"), NamedTextColor.GRAY, List.of()));
        inventory.setItem(53, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        entries.open(player, inventory, plugin);
    }

    public void openPlayerClaimDetails(Player player, UUID landId) {
        var land = lands.land(landId).filter(value -> !lands.isAdministrative(value));
        if (land.isEmpty()) { openPlayerClaims(player); return; }
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.PLAYER_CLAIM_DETAILS, locale, 27, "gui.admin-player-claim-details-title");
        holder.selectedLandId(landId);
        Inventory inventory = holder.getInventory();
        var value = land.get();
        inventory.setItem(10, item(Material.ENDER_PEARL, plugin.localeService().message(locale, "gui.admin-teleport"), NamedTextColor.AQUA,
                List.of(plugin.localeService().message(locale, "gui.admin-teleport-hint"))));
        inventory.setItem(12, playerHead(value.ownerId(), plugin.localeService().message(locale, "gui.admin-change-owner"),
                plugin.localeService().message(locale, "gui.admin-change-owner-hint", java.util.Map.of("owner", name(locale, value.ownerId())))
                        + "\n" + plugin.localeService().message(locale, "gui.hint-owner")));
        inventory.setItem(14, item(Material.PAPER, plugin.localeService().message(locale, "gui.admin-claim-statistics"), NamedTextColor.GOLD,
                List.of(plugin.localeService().message(locale, "gui.management-claimed-chunks", java.util.Map.of("count", lands.claimCount(landId))),
                        plugin.localeService().message(locale, "gui.management-owner", java.util.Map.of("name", name(locale, value.ownerId()))),
                        plugin.localeService().message(locale, "gui.hint-read-only"))));
        inventory.setItem(16, item(Material.COMPARATOR, plugin.localeService().message(locale, "features.categories"), NamedTextColor.AQUA,
                List.of(plugin.localeService().message(locale, "features.environment-hint"),
                        plugin.localeService().message(locale, "warps.open-hint"))));
        inventory.setItem(18, item(Material.FILLED_MAP, plugin.localeService().message(locale, "gui.management-chunk-map"), NamedTextColor.AQUA,
                List.of(plugin.localeService().message(locale, "gui.management-open-map"))));
        inventory.setItem(22, item(Material.ENDER_EYE, plugin.localeService().message(locale, "warps.title"), NamedTextColor.AQUA,
                List.of(plugin.localeService().message(locale, "warps.open-hint"))));
        inventory.setItem(20, item(Material.HOPPER, plugin.localeService().message(locale, "gui.admin-confirm"), NamedTextColor.RED,
                List.of(plugin.localeService().message(locale, "gui.hint-delete-player-land"),
                        plugin.localeService().message(locale, "gui.unclaim-warning"))));
        if (plugin.blockProtections().visible(player,landId)) inventory.setItem(23,plugin.blockProtectionGui().entry(player));
        inventory.setItem(26, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        GuiLayout.open(player, inventory, plugin);
    }

    /** Asks before deleting every claimed chunk and member record of one player land. */
    public void openPlayerLandDeleteConfirmation(Player player, UUID landId) {
        var land = lands.land(landId).filter(value -> !lands.isAdministrative(value));
        if (land.isEmpty()) { openPlayerClaims(player); return; }
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.PLAYER_LAND_DELETE_CONFIRM, locale, 27, "gui.admin-confirm-title");
        holder.selectedLandId(landId);
        Inventory inventory = holder.getInventory();
        inventory.setItem(11, item(Material.HOPPER, plugin.localeService().message(locale, "gui.admin-confirm"), NamedTextColor.RED,
                List.of(plugin.localeService().message(locale, "gui.hint-delete-player-land"),
                        plugin.localeService().message(locale, "gui.management-claimed-chunks", java.util.Map.of("count", lands.claimCount(landId))),
                        plugin.localeService().message(locale, "gui.unclaim-warning"))));
        inventory.setItem(15, item(Material.RED_DYE, plugin.localeService().message(locale, "gui.cancel"), NamedTextColor.RED, List.of()));
        inventory.setItem(26, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        GuiLayout.open(player, inventory, plugin);
    }

    /** Asks before deleting the complete server-owned Safe Zone land. */
    public void openAdminLandDeleteConfirmation(Player player, UUID zoneId) {
        var zone = lands.land(zoneId).filter(lands::isAdministrative).orElse(null);
        if (zone == null) { openSafeZones(player); return; }
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.ADMIN_LAND_DELETE_CONFIRM, locale, 27, "gui.admin-confirm-title");
        holder.selectedLandId(zoneId);
        Inventory inventory = holder.getInventory();
        inventory.setItem(11, item(Material.HOPPER, plugin.localeService().message(locale, "gui.admin-confirm"), NamedTextColor.RED,
                List.of(plugin.safeZoneLabel(zone, locale),
                        plugin.localeService().message(locale, "gui.unclaim-warning"))));
        inventory.setItem(15, item(Material.RED_DYE, plugin.localeService().message(locale, "gui.cancel"), NamedTextColor.RED, List.of()));
        inventory.setItem(26, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        GuiLayout.open(player, inventory, plugin);
    }

    public void openPlayerClaimMembers(Player player, UUID landId) {
        var land = lands.land(landId).filter(value -> !lands.isAdministrative(value));
        if (land.isEmpty()) { openPlayerClaims(player); return; }
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.PLAYER_CLAIM_MEMBERS, locale, 54, "gui.management-members");
        holder.selectedLandId(landId);
        Inventory inventory = holder.getInventory();
        GuiLayout.Entries entries = new GuiLayout.Entries();
        int slot = 0;
        for (var member : lands.members(landId)) {

            entries.add(() -> playerHead(member.playerId(), name(locale, member.playerId()), plugin.localeService().message(locale, "gui.admin-member-permissions", java.util.Map.of("permissions", member.permissions().toString()))), key -> {});
            slot++;
        }
        if (slot == 0) inventory.setItem(22, item(Material.GRAY_DYE, plugin.localeService().message(locale, "gui.management-no-members"), NamedTextColor.GRAY, List.of()));
        inventory.setItem(49, zoneButton(locale, Material.LIME_DYE, "gui.management-add-member", NamedTextColor.GREEN, "gui.management-choose-online"));
        inventory.setItem(53, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        entries.open(player, inventory, plugin);
    }

    public boolean teleportToClaim(Player player, UUID landId) {
        return lands.claims().stream().filter(claim -> claim.landId().equals(landId)).findFirst().map(claim -> {
            World world = Bukkit.getWorld(claim.position().worldId());
            if (world == null) return false;
            int x = claim.position().x() * 16 + 8;
            int z = claim.position().z() * 16 + 8;
            plugin.scheduler().surfaceTeleport(player, world, x, z,
                    () -> player.hasPermission("landward.admin") && lands.land(landId).isPresent()
                            && lands.landAt(claim.position()).map(value -> value.id().equals(landId)).orElse(false)
                            && plugin.isLandWorld(player.getWorld()) && plugin.isLandWorld(world),
                    ok -> { if (!ok) player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "admin.claim-no-teleport")); });
            return true;
        }).orElse(false);
    }

    public void openAdminSettings(Player player, UUID zoneId) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.ADMIN_SETTINGS, locale, 54, "gui.admin-settings");
        holder.selectedLandId(zoneId);
        Inventory inventory = holder.getInventory();
        setting(inventory, 10, Material.IRON_SWORD, locale, "gui.admin-pvp", zoneId, Rule.PVP);
        setting(inventory, 11, Material.ZOMBIE_HEAD, locale, "gui.admin-hostile-mob-kills", zoneId, Rule.HOSTILE_MOB_KILLS);
        setting(inventory, 12, Material.BEEF, locale, "gui.admin-passive-mob-kills", zoneId, Rule.PASSIVE_MOB_KILLS);
        setting(inventory, 13, Material.CREEPER_SPAWN_EGG, locale, "gui.admin-hostile-mob-spawns", zoneId, Rule.HOSTILE_MOB_SPAWNS);
        setting(inventory, 19, Material.CHEST, locale, "gui.management-containers", zoneId, Rule.CONTAINERS);
        setting(inventory, 20, Material.OAK_DOOR, locale, "gui.admin-doors", zoneId, Rule.DOORS);
        setting(inventory, 21, Material.OAK_SIGN, locale, "gui.admin-interactions", zoneId, Rule.INTERACTIONS);
        setting(inventory, 14, Material.IRON_PICKAXE, locale, "gui.management-build", zoneId, Rule.BUILD);
        setting(inventory, 15, Material.LEAD, locale, "gui.management-entity-interactions", zoneId, Rule.ENTITIES);
        if (!pvpAvailable(player, zoneId)) {
            inventory.setItem(10, item(Material.IRON_SWORD,
                    plugin.localeService().message(locale, "gui.admin-pvp") + ": "
                            + plugin.localeService().message(locale, "gui.management-unavailable"), NamedTextColor.GRAY,
                    GuiHints.pvpUnavailable(key -> plugin.localeService().message(locale, key))));
        }
        inventory.setItem(37, item(Material.LIME_DYE, plugin.localeService().message(locale, "gui.management-add-member"), NamedTextColor.GREEN, List.of(plugin.localeService().message(locale, "gui.management-choose-online"))));
        inventory.setItem(40, item(Material.PLAYER_HEAD, plugin.localeService().message(locale, "gui.management-members"), NamedTextColor.AQUA, List.of(plugin.localeService().message(locale, "gui.admin-members-hint"))));
        inventory.setItem(53, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        GuiLayout.open(player, inventory, plugin);
    }

    public void openAdminMemberChoices(Player player, UUID zoneId) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.ADMIN_ADD_MEMBERS, locale, 54, "gui.management-add-title");
        holder.selectedLandId(zoneId);
        Inventory inventory = holder.getInventory();
        GuiLayout.Entries entries = new GuiLayout.Entries();
        int slot = 0;
        for (Player target : Bukkit.getOnlinePlayers().stream().sorted(java.util.Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).toList()) {
            if (lands.permissions(target.getUniqueId(), zoneId).equals(io.github.devkruidenier.landward.model.MemberPermissions.FULL)) continue;

            entries.add(() -> playerHead(target.getUniqueId(), target.getName(), plugin.localeService().message(locale, "gui.management-add-player")), key -> holder.playersBySlot().put(key, target.getUniqueId()));
            slot++;
        }
        inventory.setItem(53, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        entries.open(player, inventory, plugin);
    }

    public void openAdminMemberList(Player player, UUID zoneId) {
        String locale = plugin.localeService().localeFor(player);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.ADMIN_MEMBERS, locale, 54, "gui.management-members");
        holder.selectedLandId(zoneId);
        Inventory inventory = holder.getInventory();
        GuiLayout.Entries entries = new GuiLayout.Entries();
        int slot = 0;
        for (var member : lands.members(zoneId)) {


            entries.add(() -> playerHead(member.playerId(), name(locale, member.playerId()), plugin.localeService().message(locale, "gui.management-manage-rights")), key -> holder.playersBySlot().put(key, member.playerId()));
            slot++;
        }
        if (slot == 0) inventory.setItem(22, item(Material.GRAY_DYE, plugin.localeService().message(locale, "gui.management-no-members"), NamedTextColor.GRAY, List.of()));
        inventory.setItem(53, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        entries.open(player, inventory, plugin);
    }

    /** Lets an administrator change the access of one trusted Safe Zone member. */
    public void openAdminMemberActions(Player player, UUID zoneId, UUID memberId) {
        String locale = plugin.localeService().localeFor(player);
        MemberPermissions permissions = lands.members(zoneId).stream()
                .filter(member -> member.playerId().equals(memberId)).findFirst()
                .map(io.github.devkruidenier.landward.model.LandMember::permissions)
                .orElse(MemberPermissions.NONE);
        ClaimAdminHolder holder = holder(ClaimAdminHolder.Screen.ADMIN_MEMBER, locale, 27, "gui.management-members");
        holder.selectedMemberId(memberId);
        holder.selectedLandId(zoneId);
        Inventory inventory = holder.getInventory();
        inventory.setItem(4, playerHead(memberId, name(locale, memberId), plugin.localeService().message(locale, "gui.management-configure-member")));
        inventory.setItem(10, permissionItem(locale, Material.IRON_PICKAXE, "gui.management-build", permissions.build()));
        inventory.setItem(13, permissionItem(locale, Material.CHEST, "gui.management-containers", permissions.containers()));
        inventory.setItem(16, permissionItem(locale, Material.LEAD, "gui.management-entities", permissions.entities()));
        inventory.setItem(22, item(Material.HOPPER, plugin.localeService().message(locale, "gui.management-remove-member"), NamedTextColor.RED,
                List.of(plugin.localeService().message(locale, "gui.management-remove-hint"))));
        inventory.setItem(26, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        GuiLayout.open(player, inventory, plugin);
    }

    boolean pvpAvailable(Player player, UUID zoneId) {
        var location = player.getLocation();
        var current = new io.github.devkruidenier.landward.model.ChunkPosition(location.getWorld().getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
        if (lands.landAt(current).map(land -> land.id().equals(zoneId)).orElse(false)) return plugin.pvpAllowed(location);
        var anchor = AdminClaimMapCenter.select(current, zoneId, lands.claims());
        World world = Bukkit.getWorld(anchor.worldId());
        return world != null && plugin.pvpAllowed(new Location(world, anchor.x() * 16.0 + 8, world.getSeaLevel(), anchor.z() * 16.0 + 8));
    }

    private ClaimAdminHolder holder(ClaimAdminHolder.Screen screen, String locale, int size, String titleKey) {
        ClaimAdminHolder holder = new ClaimAdminHolder(screen);
        Inventory inventory = GuiText.inventory(holder, size, plugin.localeService().message(locale, titleKey));
        holder.inventory(inventory);
        return holder;
    }

    private ItemStack item(Material material, String label, NamedTextColor color, List<String> lore) {
        return GuiText.item(material, label, color, lore);
    }

    private void setting(Inventory inventory, int slot, Material material, String locale, String titleKey, UUID zoneId, Rule rule) {
        boolean enabled = plugin.safeZoneAllows(zoneId, rule);
        inventory.setItem(slot, item(material,
                plugin.localeService().message(locale, titleKey) + ": " + plugin.localeService().message(locale, enabled ? "gui.management-allowed" : "gui.management-denied"),
                enabled ? NamedTextColor.GREEN : NamedTextColor.RED,
                GuiHints.setting(material.name(), true, "public", key -> plugin.localeService().message(locale, key))));
    }

    private ItemStack permissionItem(String locale, Material material, String titleKey, boolean enabled) {
        return item(material,
                plugin.localeService().message(locale, titleKey) + ": " + plugin.localeService().message(locale, enabled ? "gui.management-allowed" : "gui.management-denied"),
                enabled ? NamedTextColor.GREEN : NamedTextColor.RED,
                GuiHints.setting(material.name(), true, "member", key -> plugin.localeService().message(locale, key)));
    }

    private ItemStack playerHead(UUID id, String label, String lore) {
        ItemStack item = item(Material.PLAYER_HEAD, label, NamedTextColor.AQUA, lore.lines().toList());
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        item.setItemMeta(meta);
        return item;
    }

    /** Uses a localized fallback instead of exposing an unreadable UUID. */
    private String name(String locale, UUID id) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(id);
        return player.getName() == null ? plugin.localeService().message(locale, "gui.unknown-player") : player.getName();
    }
}
