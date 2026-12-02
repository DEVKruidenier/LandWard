package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.command.LandCommand;
import io.github.devkruidenier.landward.storage.StorageException;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.event.inventory.InventoryDragEvent;

/** Provides native anvil text entry for both creating and renaming a land. */
public final class LandRenameListener implements Listener {
    private final LandWardPlugin plugin;
    private final LandManager landManager;
    private final LandCommand command;
    private final Map<UUID, RenameAnvilHolder> sessions = new java.util.concurrent.ConcurrentHashMap<>();
    public LandRenameListener(LandWardPlugin plugin, LandManager landManager, LandCommand command) {
        this.plugin = plugin;
        this.landManager = landManager;
        this.command = command;
    }

    public void begin(Player player) { plugin.scheduler().player(player, () -> openAnvil(player, false)); }
    public void beginCreate(Player player) { plugin.scheduler().player(player, () -> openAnvil(player, true)); }

    private void openAnvil(Player player, boolean creating) {
        openAnvil(player, creating, null);
    }

    void beginSafeZone(Player player, UUID zone) {
        if (zone != null && player.hasPermission("landward.admin") && landManager.safeZone(zone) != null)
            openAnvil(player, false, zone);
    }

    private void openAnvil(Player player, boolean creating, UUID zone) {
        RenameAnvilHolder holder = new RenameAnvilHolder(creating);
        holder.safeZone(zone);
        String locale = plugin.localeService().localeFor(player);
        AnvilView view = NativeAnvilInput.create(player,
                plugin.localeService().message(locale, creating ? "gui.create-anvil-title" : "gui.management-rename"));
        player.closeInventory();
        Inventory anvil = view.getTopInventory();
        holder.setInventory(anvil);
        sessions.put(player.getUniqueId(), holder);
        ItemStack input = new ItemStack(Material.NAME_TAG);
        ItemMeta meta = input.getItemMeta();
        // A single whitespace seed gives creation a truly empty text field.
        // The native AnvilView text is the only accepted source of a name.
        String currentName = zone != null ? landManager.land(zone).map(land -> plugin.landName(land, locale)).orElse(" ")
                : creating ? " "
                : landManager.ownedBy(player.getUniqueId()).map(land -> land.name()).orElse(" ");
        meta.setDisplayName(currentName);
        input.setItemMeta(meta);
        anvil.setItem(0, input);
        // Slot 1 is a real anvil input slot. It must remain empty: putting a
        // Confirm item there made its display name look like player input on
        // Spigot. The generated output in slot 2 is the only confirm action.
        player.openInventory(view);
        if (!anvil.equals(player.getOpenInventory().getTopInventory())) sessions.remove(player.getUniqueId(), holder);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        RenameAnvilHolder holder = holder(event.getView());
        if (holder == null) return;
        String name = enteredName(event.getView());
        if (name == null) {
            event.setResult(null);
            return;
        }
        // The anvil result must keep the typed name as its display name. On
        // Spigot, giving this item an unrelated label (for example "Confirm")
        // can become the view's subsequent rename text. The action label lives
        // in lore, which is presentation-only.
        ItemStack result = new ItemStack(Material.NAME_TAG);
        ItemMeta meta = result.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(List.of(plugin.localeService().message(
                plugin.localeService().localeFor(event.getView().getPlayer()), "gui.anvil-confirm"),
                plugin.localeService().message(plugin.localeService().localeFor(event.getView().getPlayer()), "gui.hint-anvil")));
        result.setItemMeta(meta);
        event.setResult(result);
        configureRepairCost(event.getView(), holder.creating() || holder.safeZone() != null ? 0 : renameCost());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAnvilClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        RenameAnvilHolder holder = holder(event.getView());
        if (holder == null) return;
        event.setCancelled(true);
        if (event.getRawSlot() != 2) return;
        // Read the native Anvil text at the moment of submission. The value
        // shown in the result item is never an authoritative fallback.
        String name = enteredName(event.getView());
        if (name == null) return;
        GuiLayout.afterClick(event, player, plugin, () -> submit(player, holder, name));
    }

    private void submit(Player player, RenameAnvilHolder holder, String name) {
        if (holder.safeZone() != null) {
            if (!player.hasPermission("landward.admin")) { player.closeInventory(); return; }
            String locale = plugin.localeService().localeFor(player);
            try {
                landManager.renameSafeZone(holder.safeZone(), name);
                plugin.syncMapIntegrations();
                new ClaimAdminGui(plugin, landManager).openSafeZone(player, holder.safeZone());
            } catch (IllegalArgumentException invalid) {
                player.sendMessage(plugin.localeService().message(locale, "land.invalid-name"));
            } catch (StorageException failed) {
                player.sendMessage(plugin.localeService().message(locale, "general.storage-error"));
            }
            return;
        }
        if (holder.creating()) {
            player.closeInventory();
            create(player, name);
            return;
        }
        int cost = renameCost();
        if (player.getLevel() < cost) {
            player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "land.rename-not-enough-xp", Map.of("cost", cost)));
            return;
        }
        if (rename(player, name)) {
            if (cost > 0) player.setLevel(player.getLevel() - cost);
            player.closeInventory();
        }
    }

    @EventHandler
    public void onAnvilClose(InventoryCloseEvent event) {
        RenameAnvilHolder holder = holder(event.getView());
        if (holder == null) return;
        clearTemporaryItems(event.getView());
        sessions.remove(event.getPlayer().getUniqueId(), holder);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (holder(event.getView()) != null) event.setCancelled(true);
    }

    /** Removes only LandWard's temporary anvil contents before vanilla returns inputs on close. */
    private void clearTemporaryItems(InventoryView view) {
        view.getTopInventory().setItem(0, null);
        view.getTopInventory().setItem(1, null);
        view.getTopInventory().setItem(2, null);
    }

    private void configureRepairCost(AnvilView view, int cost) {
        view.setMaximumRepairCost(Math.max(40, cost));
        view.setRepairCost(cost);
    }

    private RenameAnvilHolder holder(InventoryView view) {
        if (view.getType() != InventoryType.ANVIL) return null;
        RenameAnvilHolder session = sessions.get(view.getPlayer().getUniqueId());
        return session != null && session.getInventory().equals(view.getTopInventory()) ? session : null;
    }

    private String enteredName(InventoryView view) {
        if (!(view instanceof AnvilView anvilView)) return null;
        return AnvilTextInput.capture(anvilView.getRenameText());
    }

    private void create(Player player, String name) {
        try { command.createFromMenu(player, name); }
        catch (StorageException exception) {
            plugin.getLogger().warning("Could not create land from GUI: " + exception.getMessage());
            player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
        }
    }

    private boolean rename(Player player, String name) {
        try {
            LandManager.RenameResult result = landManager.rename(player.getUniqueId(), name);
            String key = switch (result.status()) {
                case RENAMED -> "land.renamed"; case UNCHANGED -> "land.rename-unchanged";
                case NO_LAND -> "claim.no-land"; case INVALID_NAME -> "land.invalid-name"; case NAME_TAKEN -> "land.name-taken";
            };
            player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), key,
                    Map.of("name", result.land() == null ? "-" : result.land().name())));
            if (result.status() == LandManager.RenameStatus.RENAMED) plugin.syncMapIntegrations();
            return result.status() == LandManager.RenameStatus.RENAMED;
        } catch (StorageException exception) {
            plugin.getLogger().warning("Could not rename land from GUI: " + exception.getMessage());
            player.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(player), "general.storage-error"));
            return false;
        }
    }

    private int renameCost() { return Math.max(0, plugin.getConfig().getInt("rename.experience-level-cost", 0)); }
}
