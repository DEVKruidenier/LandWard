package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.model.ChunkPosition;
import io.github.devkruidenier.landward.model.Land;
import io.github.devkruidenier.landward.model.LandType;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class LandMapGui {

    private static final int SIZE = 54;
    private static final int MAP_WIDTH = 9;
    private static final int MAP_HEIGHT = 5;

    private final LandWardPlugin plugin;
    private final LandManager landManager;

    public LandMapGui(LandWardPlugin plugin, LandManager landManager) {
        this.plugin = plugin;
        this.landManager = landManager;
    }

    public void open(Player player) {
        open(player, LandMapHolder.Mode.PLAYER);
    }

    public void openAdmin(Player player) {
        open(player, LandMapHolder.Mode.ADMIN_PLAYER_CLAIMS);
    }

    /** Opens an administrator chunk map limited to one selected player land. */
    public void openAdmin(Player player, UUID landId) {
        if (landManager.land(landId).filter(land -> !landManager.isAdministrative(land)).isEmpty()) {
            new ClaimAdminGui(plugin, landManager).openPlayerClaims(player);
            return;
        }
        open(player, LandMapHolder.Mode.ADMIN_PLAYER_CLAIMS, landId);
    }

    public void openAdminClaims(Player player) {
        open(player, LandMapHolder.Mode.ADMIN_CLAIMS);
    }

    public void openAdminClaims(Player player, UUID zoneId) {
        open(player, LandMapHolder.Mode.ADMIN_CLAIMS, zoneId);
    }

    private void open(Player player, LandMapHolder.Mode mode) {
        open(player, mode, null);
    }

    private void open(Player player, LandMapHolder.Mode mode, UUID restrictedLandId) {
        var location = player.getLocation();
        ChunkPosition current = new ChunkPosition(location.getWorld().getUID(),
                location.getBlockX() >> 4, location.getBlockZ() >> 4);
        ChunkPosition origin = restrictedLandId == null ? current
                : AdminClaimMapCenter.select(current, restrictedLandId, landManager.claims());
        open(player, mode, restrictedLandId, new ChunkMapViewport(origin, 0, 0));
    }

    void reopen(Player player, LandMapHolder previous) {
        open(player, previous.mode(), previous.restrictedLandId(), previous.viewport());
    }

    void move(Player player, LandMapHolder previous, int dx, int dz) {
        var moved = previous.viewport().move(dx, dz, navigationLimit());
        if (!moved.equals(previous.viewport())) open(player, previous.mode(), previous.restrictedLandId(), moved);
    }

    private int navigationLimit() { return ChunkMapViewport.limit(plugin.getConfig().getInt("claims.map-navigation-limit", 30)); }

    private void open(Player player, LandMapHolder.Mode mode, UUID restrictedLandId, ChunkMapViewport viewport) {
        if (mode != LandMapHolder.Mode.PLAYER && !player.hasPermission("landward.admin")) { player.closeInventory(); return; }
        boolean safeZone = mode == LandMapHolder.Mode.ADMIN_CLAIMS;
        Land selected = restrictedLandId == null ? null : landManager.land(restrictedLandId)
                .filter(land -> landManager.isAdministrative(land) == safeZone).orElse(null);
        if (restrictedLandId != null && selected == null) {
            var gui = new ClaimAdminGui(plugin, landManager);
            if (safeZone) gui.openSafeZones(player); else gui.openPlayerClaims(player);
            return;
        }
        String locale = plugin.localeService().localeFor(player);
        LandMapHolder holder = new LandMapHolder(mode, restrictedLandId, viewport.move(0, 0, navigationLimit()));
        Inventory inventory = GuiText.inventory(
                holder,
                SIZE,
                safeZone && selected != null ? plugin.safeZoneLabel(selected, locale) : plugin.localeService().message(locale, switch (mode) {
                    case PLAYER -> "gui.map-title";
                    case ADMIN_PLAYER_CLAIMS -> "gui.admin-player-claims-title";
                    case ADMIN_CLAIMS -> "gui.admin-claims-title";
                })
        );
        holder.setInventory(inventory);

        fillMap(inventory, holder, player, locale);
        navigation(inventory, holder, locale);
        inventory.setItem(53, item(
                Material.ARROW,
                plugin.localeService().message(locale, "gui.management-back"),
                NamedTextColor.YELLOW,
                List.of()
        ));
        GuiLayout.open(player, inventory, plugin);
    }

    private void navigation(Inventory inventory, LandMapHolder holder, String locale) {
        var viewport = holder.viewport();
        int[][] controls = {{47,-1,0},{48,0,-1},{50,0,1},{51,1,0}};
        String[] directions = {"west", "north", "south", "east"};
        for (int i = 0; i < controls.length; i++) {
            var control = controls[i];
            boolean available = !viewport.equals(viewport.move(control[1], control[2], navigationLimit()));
            inventory.setItem(control[0], item(available ? Material.CYAN_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE,
                    plugin.localeService().message(locale, "gui.map-" + directions[i]),
                    available ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY,
                    List.of(plugin.localeService().message(locale, available ? "gui.map-move-hint" : "gui.map-limit-hint"))));
        }
        inventory.setItem(49, item(Material.PAPER, plugin.localeService().message(locale, "gui.map-offset",
                Map.of("x", viewport.offsetX(), "z", viewport.offsetZ())), NamedTextColor.AQUA,
                List.of(plugin.localeService().message(locale, "gui.map-range", Map.of("limit", navigationLimit())))));
    }

    public void openUnclaimConfirmation(Player player, ChunkPosition position, boolean administrator, boolean administrativeClaims) {
        openUnclaimConfirmation(player, position, administrator, administrativeClaims, null);
    }

    public void openUnclaimConfirmation(Player player, ChunkPosition position, boolean administrator, boolean administrativeClaims, UUID restrictedLandId) {
        UUID expectedLandId = landManager.landAt(position)
                .filter(land -> restrictedLandId == null || restrictedLandId.equals(land.id()))
                .filter(land -> landManager.isAdministrative(land) == administrativeClaims)
                .map(land -> land.id()).orElse(null);
        openUnclaimConfirmation(player, position, administrator, administrativeClaims, restrictedLandId, null, expectedLandId);
    }

    void openUnclaimConfirmation(Player player, ChunkPosition position, boolean administrator, boolean administrativeClaims,
                                 UUID restrictedLandId, LandMapHolder returnMap, UUID expectedLandId) {
        String locale = plugin.localeService().localeFor(player);
        UnclaimConfirmationHolder holder = new UnclaimConfirmationHolder(position, administrator, administrativeClaims, restrictedLandId, returnMap, expectedLandId);
        Inventory inventory = GuiText.inventory(holder, 27, plugin.localeService().message(locale, administrator ? "gui.admin-confirm-title" : "gui.unclaim-confirm-title"));
        holder.setInventory(inventory);
        inventory.setItem(11, item(Material.HOPPER, plugin.localeService().message(locale, administrator ? "gui.admin-confirm" : "gui.unclaim-confirm"), NamedTextColor.GREEN, List.of(
                plugin.localeService().message(locale, "gui.coordinates", Map.of("x", position.x(), "z", position.z())),
                plugin.localeService().message(locale, "gui.unclaim-warning")
        )));
        inventory.setItem(15, item(Material.RED_DYE, plugin.localeService().message(locale, "gui.cancel"), NamedTextColor.RED, List.of()));
        inventory.setItem(26, item(Material.ARROW, plugin.localeService().message(locale, "gui.management-back"), NamedTextColor.YELLOW, List.of()));
        GuiLayout.open(player, inventory, plugin);
    }

    private void fillMap(Inventory inventory, LandMapHolder holder, Player player, String locale) {
        var location = player.getLocation();
        ChunkPosition currentPosition = new ChunkPosition(location.getWorld().getUID(),
                location.getBlockX() >> 4, location.getBlockZ() >> 4);
        Map<UUID, String> ownerNames = new HashMap<>();
        for (int mapZ = 0; mapZ < MAP_HEIGHT; mapZ++) {
            for (int mapX = 0; mapX < MAP_WIDTH; mapX++) {
                int slot = mapZ * 9 + mapX;
                ChunkPosition position = holder.viewport().chunk(slot);
                int chunkX = position.x();
                int chunkZ = position.z();
                // Ordinary maps still put the player at slot 22. A remotely
                // viewed land must never label its center as the player's location.
                boolean current = position.equals(currentPosition);
                Optional<Land> land = landManager.landAt(position);
                holder.chunksBySlot().put(slot, position);
                inventory.setItem(
                        slot,
                        chunkItem(locale, player, holder, land, chunkX, chunkZ, current, ownerNames)
                );
            }
        }
    }

    private ItemStack chunkItem(
            String locale,
            Player player,
            LandMapHolder holder,
            Optional<Land> land,
            int chunkX,
            int chunkZ,
            boolean current,
            Map<UUID, String> ownerNames
    ) {
        Material material;
        NamedTextColor color;
        String title;
        String status;
        if (land.isEmpty()) {
            material = Material.GRAY_STAINED_GLASS_PANE;
            color = NamedTextColor.GRAY;
            title = plugin.localeService().message(locale, "gui.unclaimed");
            status = plugin.localeService().message(locale, "gui.status-unclaimed");
        } else if (landManager.typeOf(land.get()) == LandType.ADMIN) {
            var profile = landManager.safeZone(land.get().id());
            material = profile == null ? Material.PURPLE_STAINED_GLASS_PANE : SafeZoneColors.forNumber(profile.number());
            color = NamedTextColor.LIGHT_PURPLE;
            title = plugin.safeZoneLabel(land.get(), locale);
            status = plugin.localeService().message(locale, "gui.status-admin");
        } else if (landManager.canUseWarps(player.getUniqueId(), land.get().id())) {
            material = Material.LIME_STAINED_GLASS_PANE;
            color = NamedTextColor.GREEN;
            title = land.get().name();
            status = plugin.localeService().message(locale, land.get().ownerId().equals(player.getUniqueId())
                    ? "gui.status-yours"
                    : "gui.status-member");
        } else {
            material = Material.RED_STAINED_GLASS_PANE;
            color = NamedTextColor.RED;
            title = land.get().name();
            status = plugin.localeService().message(locale, "gui.status-other");
        }
        java.util.ArrayList<String> lore = new java.util.ArrayList<>();
        if (current) lore.add(plugin.localeService().message(locale, "gui.current-chunk"));
        lore.add(status);
        if (land.isEmpty()) {
            lore.add(plugin.localeService().message(locale, "gui.click-to-claim"));
        } else {
            if (landManager.isAdministrative(land.get())) {
                if (current) lore.add(title);
            } else {
                String owner = ownerNames.computeIfAbsent(land.get().ownerId(), id -> {
                    String name = Bukkit.getOfflinePlayer(id).getName();
                    return name == null ? "-" : name;
                });
                lore.add(plugin.localeService().message(locale, "gui.management-owner", Map.of("name", owner)));
            }
            boolean removable = holder.administrator()
                    ? (landManager.typeOf(land.get()) == LandType.ADMIN) == holder.administrativeClaims()
                        && (holder.restrictedLandId() == null || holder.restrictedLandId().equals(land.get().id()))
                    : land.get().ownerId().equals(player.getUniqueId());
            if (removable) lore.add(plugin.localeService().message(locale, "gui.hint-unclaim"));
        }
        lore.add(plugin.localeService().message(locale, "gui.coordinates", Map.of("x", chunkX, "z", chunkZ)));
        if (current) {
            material = Material.COMPASS;
            color = NamedTextColor.GOLD;
            title = plugin.localeService().message(locale, "gui.current-chunk");
        }
        return item(material, title, color, lore);
    }

    private ItemStack item(Material material, String title, NamedTextColor color, List<String> lore) {
        ItemStack item = GuiText.item(material, title, color, lore);
        ItemMeta meta = item.getItemMeta();
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        item.setItemMeta(meta);
        return item;
    }
}
