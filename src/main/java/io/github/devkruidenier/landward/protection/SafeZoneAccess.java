package io.github.devkruidenier.landward.protection;

import io.github.devkruidenier.landward.model.MemberPermissions;

/** Independent public Safe Zone access and explicitly granted member rights. */
final class SafeZoneAccess {
    enum DamageTarget { PLAYER, HOSTILE_MOB, PASSIVE_MOB, OTHER_ENTITY }

    private SafeZoneAccess() {}
    static boolean allowed(MemberPermissions.Permission permission, MemberPermissions member,
                           boolean publicBuild, boolean publicContainers, boolean publicEntities) {
        return switch (permission) {
            case BUILD -> member.build() || publicBuild;
            case CONTAINERS -> member.containers() || publicContainers;
            case ENTITIES -> member.entities() || publicEntities;
        };
    }

    static boolean damageAllowed(DamageTarget target, MemberPermissions member, boolean publicAllowed) {
        return publicAllowed || target == DamageTarget.OTHER_ENTITY && member.entities();
    }
}
