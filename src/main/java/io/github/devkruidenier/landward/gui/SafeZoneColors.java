package io.github.devkruidenier.landward.gui;

import org.bukkit.Material;

/** Palette excludes the ordinary map's land, wilderness and conflict colors. */
final class SafeZoneColors {
    private static final Material[] COLORS = {
            Material.PURPLE_STAINED_GLASS_PANE, Material.BLUE_STAINED_GLASS_PANE,
            Material.ORANGE_STAINED_GLASS_PANE, Material.MAGENTA_STAINED_GLASS_PANE,
            Material.YELLOW_STAINED_GLASS_PANE, Material.CYAN_STAINED_GLASS_PANE,
            Material.PINK_STAINED_GLASS_PANE, Material.BROWN_STAINED_GLASS_PANE
    };
    private SafeZoneColors() {}

    static Material forNumber(int number) {
        return COLORS[Math.floorMod(number - 1, COLORS.length)];
    }
}
