package io.github.devkruidenier.landward.admin;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.bukkit.entity.Player;

/**
 * Keeps the administrator protection bypass deliberately temporary. Possessing the
 * permission only permits toggling it; it never silently grants the bypass.
 */
public final class AdminBypassService {
    private final ConcurrentHashMap<UUID, Boolean> enabledPlayers = new ConcurrentHashMap<>();

    /** Toggles bypass for the current login session and returns its new state. */
    public boolean toggle(UUID playerId) {
        return enabledPlayers.compute(playerId, (id, enabled) -> enabled == null ? Boolean.TRUE : null) != null;
    }

    public boolean isEnabled(UUID playerId) {
        return enabledPlayers.containsKey(playerId);
    }

    /** Call on the player's owning thread. Permission is required for every use. */
    public boolean isEnabled(Player player) {
        return isEnabled(player.getUniqueId(), () -> player.hasPermission("landward.bypass"));
    }

    boolean isEnabled(UUID playerId, BooleanSupplier hasPermission) {
        if (!isEnabled(playerId)) return false;
        if (hasPermission.getAsBoolean()) return true;
        clear(playerId);
        return false;
    }

    public void clear(UUID playerId) {
        enabledPlayers.remove(playerId);
    }
}
