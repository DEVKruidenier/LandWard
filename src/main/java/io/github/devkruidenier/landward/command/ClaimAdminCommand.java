package io.github.devkruidenier.landward.command;

import io.github.devkruidenier.landward.LandWardPlugin;
import io.github.devkruidenier.landward.claim.LandManager;
import io.github.devkruidenier.landward.gui.ClaimAdminGui;
import io.github.devkruidenier.landward.storage.LandStorage;
import io.github.devkruidenier.landward.storage.StorageException;
import io.github.devkruidenier.landward.storage.migration.StorageMigrationService;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Opens the administrator version of the local chunk map. Permission is also declared in plugin.yml. */
public final class ClaimAdminCommand implements CommandExecutor, TabCompleter {
    private final LandWardPlugin plugin;
    private final LandManager landManager;

    public ClaimAdminCommand(LandWardPlugin plugin, LandManager landManager) {
        this.plugin = plugin;
        this.landManager = landManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (sender instanceof Player player && !plugin.scheduler().owns(player)) {
            plugin.scheduler().player(player, () -> onCommand(sender, command, label, args));
            return true;
        }
        if (!sender.hasPermission("landward.admin")) {
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "general.no-permission"));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            plugin.scheduler().global(() -> {
                String key = plugin.reloadLandWard() ? "general.reloaded" : "general.reload-failed";
                plugin.scheduler().sender(sender, () -> sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), key)));
            });
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("migrate")) {
            synchronized (landManager) { migrate(sender, args); }
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("storage")) {
            synchronized (landManager) { storage(sender, args); }
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "general.player-only"));
            return true;
        }
        new ClaimAdminGui(plugin, landManager).openMain(player);
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) return List.of("reload", "migrate", "storage").stream().filter(value -> value.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).toList();
        if (args.length == 2 && args[0].equalsIgnoreCase("migrate")) return List.of("sqlite", "mysql").stream().filter(value -> value.startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).toList();
        if (args.length == 3 && args[0].equalsIgnoreCase("migrate") && "confirm".startsWith(args[2].toLowerCase(java.util.Locale.ROOT))) return List.of("confirm");
        if (args.length == 2 && args[0].equalsIgnoreCase("storage")) return List.of("status", "clear").stream().filter(value -> value.startsWith(args[1].toLowerCase(java.util.Locale.ROOT))).toList();
        if (args.length == 3 && args[0].equalsIgnoreCase("storage")) return List.of("sqlite", "mysql").stream().filter(value -> value.startsWith(args[2].toLowerCase(java.util.Locale.ROOT))).toList();
        if (args.length == 4 && args[0].equalsIgnoreCase("storage") && args[1].equalsIgnoreCase("clear") && "confirm".startsWith(args[3].toLowerCase(java.util.Locale.ROOT))) return List.of("confirm");
        return List.of();
    }

    private void storage(CommandSender sender, String[] args) {
        if (!sender.hasPermission("landward.dbadmin")) {
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "general.no-permission"));
            return;
        }
        if (args.length < 3 || !(args[1].equalsIgnoreCase("status") || args[1].equalsIgnoreCase("clear"))
                || !(args[2].equalsIgnoreCase("sqlite") || args[2].equalsIgnoreCase("mysql"))
                || (args[1].equalsIgnoreCase("clear") && (args.length != 4 || !args[3].equalsIgnoreCase("confirm")))) {
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "admin.storage-usage"));
            return;
        }
        if (args[1].equalsIgnoreCase("clear") && plugin.storage().type().equalsIgnoreCase(args[2])) {
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "admin.migration-same-type"));
            return;
        }
        if (args[1].equalsIgnoreCase("clear")
                && plugin.getServer().getOnlinePlayers().stream().anyMatch(player -> !(sender instanceof Player invoker)
                        || !player.getUniqueId().equals(invoker.getUniqueId()))) {
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "admin.migration-online"));
            return;
        }
        LandStorage target = null;
        try {
            target = plugin.createStorage(args[2]);
            StorageMigrationService service = new StorageMigrationService(plugin.getDataFolder().toPath().resolve("migration-backups"));
            if (args[1].equalsIgnoreCase("status")) {
                var status = service.inspect(target);
                sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender),
                        status.empty() ? "admin.storage-status-empty" : "admin.storage-status",
                        java.util.Map.of("type", status.type(), "lands", status.lands(), "claims", status.claims(), "members", status.members())));
            } else {
                var result = service.clear(target);
                if (result.alreadyEmpty()) {
                    sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "admin.storage-already-empty"));
                } else {
                    sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "admin.storage-cleared",
                            java.util.Map.of("backup", result.backup().getFileName())));
                }
            }
        } catch (StorageException | IllegalArgumentException exception) {
            plugin.getLogger().warning("Storage maintenance failed: " + exception.getMessage());
            sender.sendMessage(plugin.localeService().message(plugin.localeService().localeFor(sender), "admin.storage-failed"));
        } finally {
            if (target != null) try { target.close(); } catch (StorageException ignored) { }
        }
    }

    private void migrate(CommandSender sender, String[] args) {
        String locale = plugin.localeService().localeFor(sender);
        if (!sender.hasPermission("landward.dbadmin")) {
            sender.sendMessage(plugin.localeService().message(locale, "general.no-permission"));
            return;
        }
        if (args.length != 3 || !(args[1].equalsIgnoreCase("sqlite") || args[1].equalsIgnoreCase("mysql")) || !args[2].equalsIgnoreCase("confirm")) {
            sender.sendMessage(plugin.localeService().message(locale, "admin.migration-usage"));
            return;
        }
        String targetType = args[1].toLowerCase(java.util.Locale.ROOT);
        if (plugin.storage().type().equalsIgnoreCase(targetType)) {
            sender.sendMessage(plugin.localeService().message(locale, "admin.migration-same-type"));
            return;
        }
        LandStorage target = null;
        String phase="CREATE_TARGET";
        LandStorage source=plugin.storage();
        try {
            sender.sendMessage(plugin.localeService().message(locale, "admin.migration-live-started"));
            target = plugin.createStorage(targetType);
            phase="MIGRATE_AND_VERIFY";
            StorageMigrationService.MigrationResult result = new StorageMigrationService(plugin.getDataFolder().toPath().resolve("migration-backups"))
                    .migrate(plugin.storage(), target);
            phase="ACTIVATE_TARGET";
            plugin.activateMigratedStorage(target, targetType);
            target = null;
            sender.sendMessage(plugin.localeService().message(locale, "admin.migration-live-complete", java.util.Map.of(
                    "backup", result.backup().getFileName(), "lands", result.lands(), "claims", result.claims(), "members", result.members()
            )));
        } catch (StorageException | IllegalArgumentException exception) {
            plugin.getLogger().warning("Storage migration failed at "+phase+" ("+source.type()+" -> "+targetType+").");
            for(String detail:String.valueOf(exception.getMessage()).split("; ")) plugin.getLogger().warning("  "+detail);
            plugin.getLogger().warning("  Active storage="+plugin.storage().type()+"; previous source="+(plugin.storage()==source?"still active":"switched"));
            sender.sendMessage(plugin.localeService().message(locale, "admin.migration-failed"));
        } finally {
            if (target != null) {
                try { target.close(); }
                catch (StorageException exception) { plugin.getLogger().warning("Could not close migration target: " + exception.getMessage()); }
            }
        }
    }
}
