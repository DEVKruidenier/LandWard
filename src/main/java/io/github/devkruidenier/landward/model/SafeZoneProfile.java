package io.github.devkruidenier.landward.model;

import java.util.Set;

/** Persistent display identity and public access settings for a server-owned land. */
public record SafeZoneProfile(int number, String customName, Set<Rule> publicRules) {
    public SafeZoneProfile {
        if (number < 1) throw new IllegalArgumentException("Invalid Safe Zone number");
        customName = java.util.Objects.requireNonNull(customName);
        publicRules = Set.copyOf(publicRules);
    }

    public enum Rule {
        BUILD, CONTAINERS, ENTITIES, PVP, HOSTILE_MOB_KILLS, PASSIVE_MOB_KILLS,
        DOORS, INTERACTIONS, HOSTILE_MOB_SPAWNS;

        public String configKey() {
            return "admin-claims.protection.allow-" + name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        }
    }
}
