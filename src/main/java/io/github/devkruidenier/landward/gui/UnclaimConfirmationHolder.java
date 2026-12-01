package io.github.devkruidenier.landward.gui;

import io.github.devkruidenier.landward.model.ChunkPosition;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/** Inventory identity and immutable target for the unclaim confirmation screen. */
public final class UnclaimConfirmationHolder implements InventoryHolder {
    private final ChunkPosition position;
    private final boolean administrator;
    private final boolean administrativeClaims;
    private final UUID restrictedLandId;
    private final UUID expectedLandId;
    private final LandMapHolder returnMap;
    private Inventory inventory;

    public UnclaimConfirmationHolder(ChunkPosition position, boolean administrator, boolean administrativeClaims) {
        this(position, administrator, administrativeClaims, null);
    }

    public UnclaimConfirmationHolder(ChunkPosition position, boolean administrator, boolean administrativeClaims, UUID restrictedLandId) {
        this(position, administrator, administrativeClaims, restrictedLandId, null, restrictedLandId);
    }

    UnclaimConfirmationHolder(ChunkPosition position, boolean administrator, boolean administrativeClaims, UUID restrictedLandId,
                              LandMapHolder returnMap, UUID expectedLandId) {
        this.position = position;
        this.administrator = administrator;
        this.administrativeClaims = administrativeClaims;
        this.restrictedLandId = restrictedLandId;
        this.returnMap = returnMap;
        this.expectedLandId = expectedLandId;
    }

    public ChunkPosition position() {
        return position;
    }

    boolean administrator() { return administrator; }
    boolean administrativeClaims() { return administrativeClaims; }
    UUID restrictedLandId() { return restrictedLandId; }
    UUID expectedLandId() { return expectedLandId; }
    LandMapHolder returnMap() { return returnMap; }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        if (inventory == null) throw new IllegalStateException("Confirmation inventory has not been initialized");
        return inventory;
    }
}
