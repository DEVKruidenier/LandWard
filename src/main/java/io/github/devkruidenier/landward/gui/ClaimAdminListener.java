package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.SafeZoneProfile.Rule;
import io.github.devkruidenier.landward.storage.StorageException;
import org.bukkit.ChatColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

import java.util.UUID;

/** Handles the administrative claim menu without exposing mutating actions to players. */
public final class ClaimAdminListener implements Listener {
    private final LandWardPlugin plugin;
    private final LandManager lands;

    private final LandRenameListener renameListener;

    public ClaimAdminListener(LandWardPlugin plugin, LandManager lands, LandRenameListener renameListener) {
        this.plugin = plugin;
        this.lands = lands;
        this.renameListener = renameListener;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        Inventory inventory = event.getView().getTopInventory();
        if (!(inventory.getHolder() instanceof ClaimAdminHolder holder)) return;
        event.setCancelled(true);
        int rawSlot = event.getRawSlot();
        if (!(event.getWhoClicked() instanceof Player player) || rawSlot < 0 || rawSlot >= inventory.getSize()) return;
        if (GuiLayout.action(inventory, rawSlot) == -1) return;
        GuiLayout.afterClick(event, player, plugin, () -> handleClick(player, holder, inventory, rawSlot));
    }

    private void handleClick(Player player, ClaimAdminHolder holder, Inventory inventory, int rawSlot) {
        if (!player.hasPermission("landward.admin")) { player.closeInventory(); return; }
        if (GuiLayout.navigation(player, inventory, rawSlot)) return;
        int slot = GuiLayout.action(inventory, rawSlot);
        if (slot < 0) return;
        ClaimAdminGui gui = new ClaimAdminGui(plugin, lands);
        if (holder.screen() == ClaimAdminHolder.Screen.MAIN) {
            if (slot == 9) gui.openPlayerClaims(player);
            else if (slot == 11) gui.openSafeZones(player);
            else if (slot == 13) {
                UUID zone = currentZone(player);
                if (zone != null) plugin.landFeaturesGui().open(player, zone, true);
                else gui.openSafeZones(player);
            }
            else if (slot == 15) {
                plugin.scheduler().global(() -> {
                    boolean reloaded = plugin.reloadLandWard();
                    plugin.scheduler().player(player, () -> {
                        if (!player.hasPermission("landward.admin")) return;
                        player.sendMessage(ChatColor.GOLD + "LandWard " + ChatColor.DARK_GRAY + "» "
                                + (reloaded ? ChatColor.GREEN : ChatColor.RED)
                                + plugin.localeService().message(plugin.localeService().localeFor(player),
                                        reloaded ? "general.reloaded" : "general.reload-failed"));
                        if (inventory.equals(player.getOpenInventory().getTopInventory())) gui.openMain(player);
                    });
                });
            }
            else if (slot == 17) gui.openWorlds(player);
            else if (slot == 20) {
                UUID zone = currentZone(player);
                if (zone == null) gui.openSafeZones(player);
                else gui.openAdminLandDeleteConfirmation(player, zone);
            }
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.SAFE_ZONES) {
            if (slot == 53) gui.openMain(player);
            else if (slot == 49) createSafeZone(player, gui);
            else if (holder.landsBySlot().containsKey(slot)) gui.openSafeZone(player, holder.landsBySlot().get(slot));
            return;
        }
        UUID zoneId = holder.selectedLandId();
        if (holder.screen() == ClaimAdminHolder.Screen.SAFE_ZONE) {
            if (slot == 26 || lands.safeZone(zoneId) == null) { gui.openSafeZones(player); return; }
            switch (slot) {
                case 9 -> new LandMapGui(plugin, lands).openAdminClaims(player, zoneId);
                case 10 -> plugin.landFeaturesGui().open(player, zoneId, true);
                case 11 -> teleportToClaim(player, gui, zoneId);
                case 12 -> gui.openAdminMemberList(player, zoneId);
                case 14 -> renameListener.beginSafeZone(player, zoneId);
                case 16 -> {
                    try {
                        lands.renameSafeZone(zoneId, "");
                        plugin.syncMapIntegrations();
                    } catch (StorageException exception) { message(player, "general.storage-error"); }
                    gui.openSafeZone(player, zoneId);
                }
                case 17 -> gui.openAdminLandDeleteConfirmation(player, zoneId);
            }
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.PLAYER_CLAIMS) {
            if (slot == 53) { gui.openMain(player); return; }
            UUID landId = holder.landsBySlot().get(slot);
            if (landId != null) gui.openPlayerClaimDetails(player, landId);
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.PLAYER_CLAIM_DETAILS) {
            if (slot==23 && holder.selectedLandId()!=null) { plugin.blockProtectionGui().main(player,holder.selectedLandId());return; }
            UUID landId = holder.selectedLandId();
            if (landId == null) { gui.openPlayerClaims(player); return; }
            if (slot == 26) { gui.openPlayerClaims(player); return; }
            if (slot == 10) {
                teleportToClaim(player, gui, landId);
                return;
            }
            if (slot == 12) { player.closeInventory(); plugin.adminOwnerChangeListener().begin(player, landId); return; }
            if (slot == 16) plugin.landFeaturesGui().open(player, landId, true);
            if (slot == 22) plugin.landFeaturesGui().openWarps(player, landId, true);
            if (slot == 18) {
                new LandMapGui(plugin, lands).openAdmin(player, landId);
                return;
            }
            if (slot == 20) gui.openPlayerLandDeleteConfirmation(player, landId);
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.PLAYER_CLAIM_MEMBERS) {
            if (slot == 53 && holder.selectedLandId() != null) gui.openPlayerClaimDetails(player, holder.selectedLandId());
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.PLAYER_LAND_DELETE_CONFIRM) {
            UUID landId = holder.selectedLandId();
            if (slot == 11 && landId != null) {
                try {
                    if (lands.deletePlayerLandById(landId).isPresent()) {
                        plugin.syncMapIntegrations();
                        plugin.refreshAnalyticsIntegration();
                    }
                } catch (io.github.devkruidenier.landward.storage.StorageException exception) {
                    player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
                }
            }
            if (slot == 11 || slot == 15 || slot == 26) gui.openPlayerClaims(player);
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.ADMIN_LAND_DELETE_CONFIRM) {
            if (slot == 11 && holder.selectedLandId() != null) {
                try {
                    if (lands.deleteAdministrativeLand(holder.selectedLandId()).isPresent()) {
                        plugin.syncMapIntegrations();
                        plugin.refreshAnalyticsIntegration();
                    }
                } catch (io.github.devkruidenier.landward.storage.StorageException exception) {
                    player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
                }
            }
            if (slot == 11) gui.openSafeZones(player);
            else if (slot == 15 || slot == 26) gui.openSafeZone(player, zoneId);
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.ADMIN_SETTINGS) {
            if (slot == 10 && !gui.pvpAvailable(player, zoneId)) { gui.openAdminSettings(player, zoneId); return; }
            if (slot == 53) { plugin.landFeaturesGui().open(player, zoneId, true); return; }
            if (slot == 37) { gui.openAdminMemberChoices(player, zoneId); return; }
            if (slot == 40) { gui.openAdminMemberList(player, zoneId); return; }
            Rule rule = switch (slot) {
                case 10 -> Rule.PVP;
                case 11 -> Rule.HOSTILE_MOB_KILLS;
                case 12 -> Rule.PASSIVE_MOB_KILLS;
                case 13 -> Rule.HOSTILE_MOB_SPAWNS;
                case 14 -> Rule.BUILD;
                case 15 -> Rule.ENTITIES;
                case 19 -> Rule.CONTAINERS;
                case 20 -> Rule.DOORS;
                case 21 -> Rule.INTERACTIONS;
                default -> null;
            };
            if (rule != null) {
                try { lands.toggleSafeZoneRule(zoneId, rule); }
                catch (StorageException exception) { message(player, "general.storage-error"); }
                gui.openAdminSettings(player, zoneId);
            }
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.ADMIN_ADD_MEMBERS) {
            if (slot == 53) { gui.openAdminMemberList(player, zoneId); return; }
            UUID member = holder.playersBySlot().get(slot);
            if (member != null) {
                try {
                    lands.addAdministrativeMember(zoneId, member);
                    plugin.refreshAnalyticsIntegration();
                } catch (io.github.devkruidenier.landward.storage.StorageException exception) {
                    player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
                }
                gui.openAdminMemberList(player, zoneId);
            }
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.ADMIN_MEMBERS) {
            if (slot == 53) { gui.openSafeZone(player, zoneId); return; }
            if (slot == 49) { gui.openAdminMemberChoices(player, zoneId); return; }
            UUID member = holder.playersBySlot().get(slot);
            if (member != null) gui.openAdminMemberActions(player, zoneId, member);
            return;
        }
        if (holder.screen() == ClaimAdminHolder.Screen.ADMIN_MEMBER) {
            if (slot == 26) { gui.openAdminMemberList(player, zoneId); return; }
            UUID member = holder.selectedMemberId();
            if (member == null) { gui.openAdminMemberList(player, zoneId); return; }
            if (slot == 22) {
                try {
                    lands.removeAdministrativeMember(zoneId, member);
                    plugin.refreshAnalyticsIntegration();
                } catch (io.github.devkruidenier.landward.storage.StorageException exception) {
                    player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
                }
                gui.openAdminMemberList(player, zoneId);
                return;
            }
            io.github.devkruidenier.landward.model.MemberPermissions.Permission permission = switch (slot) {
                case 10 -> io.github.devkruidenier.landward.model.MemberPermissions.Permission.BUILD;
                case 13 -> io.github.devkruidenier.landward.model.MemberPermissions.Permission.CONTAINERS;
                case 16 -> io.github.devkruidenier.landward.model.MemberPermissions.Permission.ENTITIES;
                default -> null;
            };
            if (permission != null) {
                var current = lands.members(zoneId).stream()
                        .filter(value -> value.playerId().equals(member)).findFirst().orElse(null);
                if (current != null) {
                    boolean enabled = switch (permission) {
                        case BUILD -> !current.permissions().build();
                        case CONTAINERS -> !current.permissions().containers();
                        case ENTITIES -> !current.permissions().entities();
                    };
                    try {
                        lands.updateAdministrativeMemberPermission(zoneId, member, permission, enabled);
                        plugin.refreshAnalyticsIntegration();
                    } catch (io.github.devkruidenier.landward.storage.StorageException exception) {
                        player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
                    }
                }
                gui.openAdminMemberActions(player, zoneId, member);
            }
            return;
        }
        if (slot == 53) { gui.openMain(player); return; }
        String worldName = holder.worldsBySlot().get(slot);
        if (worldName == null) return;
        World world = Bukkit.getWorld(worldName);
        if (world == null) { gui.openWorlds(player); return; }
        plugin.setLandWorldEnabled(world, !plugin.isLandWorld(world));
        gui.openWorlds(player);
    }

    private static ChunkPosition currentChunk(Player player) {
        var location = player.getLocation();
        return new ChunkPosition(location.getWorld().getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    private UUID currentZone(Player player) {
        return lands.landAt(currentChunk(player)).filter(lands::isAdministrative)
                .map(land -> land.id()).orElse(null);
    }

    private void createSafeZone(Player player, ClaimAdminGui gui) {
        if (!plugin.isLandWorld(player.getWorld())) { message(player, "claim.world-disabled"); return; }
        String locale = plugin.localeService().localeFor(player);
        try {
            var result = lands.createSafeZone(plugin.getConfig().getString("admin-claims.default-name", ""),
                    currentChunk(player), plugin.safeZoneDefaults());
            if (result.status() == LandManager.AdminClaimStatus.CREATED) {
                plugin.syncMapIntegrations();
                plugin.refreshAnalyticsIntegration();
                gui.openSafeZone(player, result.land().id());
            } else if (result.land() != null) {
                player.sendMessage(plugin.localeService().message(locale, "claim.already-claimed",
                        java.util.Map.of("name", plugin.landName(result.land(), locale))));
            }
        } catch (IllegalArgumentException exception) { message(player, "land.invalid-name"); }
        catch (StorageException exception) { message(player, "general.storage-error"); }
    }

    private void teleportToClaim(Player player, ClaimAdminGui gui, UUID landId) {
        if (!gui.teleportToClaim(player, landId)) message(player, "admin.claim-no-teleport");
    }

    private void message(Player player, String key) {
        player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), key));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ClaimAdminHolder) event.setCancelled(true);
    }
}
