package io.github.devkruidenier.landward.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Identifies one native LandWard create or rename anvil session. */
final class RenameAnvilHolder implements InventoryHolder {
    private final boolean creating;
    private Inventory inventory;

    RenameAnvilHolder(boolean creating) {
        this.creating = creating;
    }

    boolean creating() {
        return creating;
    }

    void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        if (inventory == null) {
            throw new IllegalStateException("Anvil inventory has not been created yet");
        }
        return inventory;
    }
}
