package io.github.devkruidenier.landward.protection;

import io.github.devkruidenier.landward.model.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.devkruidenier.landward.protection.ClaimBlockAccess.Target.*;

class PlayerClaimInteractionAccessTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final Land denied = new Land(UUID.randomUUID(), owner, "Rotterdam", Instant.EPOCH,
            MemberPermissions.NONE, new LandProtectionSettings(false, false, false, false, false, false));

    @Test void ownerCanOpenDoorAndUseControlsWithAllMemberSettingsDenied() {
        assertTrue(PlayerClaimInteractionAccess.allowed(owner, denied, MemberPermissions.FULL, true, DOOR));
        assertTrue(PlayerClaimInteractionAccess.allowed(owner, denied, MemberPermissions.FULL, true, CONTROL));
        assertFalse(denied.protectionSettings().doors());
        assertFalse(denied.protectionSettings().interactions());
    }

    @Test void ownershipIsIndependentOfDefaultOrCachedMemberRights() {
        for (var target : ClaimBlockAccess.Target.values()) {
            assertTrue(PlayerClaimInteractionAccess.allowed(owner, denied, MemberPermissions.NONE, false, target));
        }
    }

    @Test void membersStillRespectDisabledDoorAndControlSettings() {
        assertFalse(PlayerClaimInteractionAccess.allowed(other, denied, MemberPermissions.FULL, true, DOOR));
        assertFalse(PlayerClaimInteractionAccess.allowed(other, denied, MemberPermissions.FULL, true, CONTROL));
        assertTrue(PlayerClaimInteractionAccess.allowed(other, denied, MemberPermissions.FULL, true, BUILD));
        assertTrue(PlayerClaimInteractionAccess.allowed(other, denied, MemberPermissions.FULL, true, CONTAINER));
    }

    @Test void enabledMemberSettingsDoNotGrantVisitorsAccess() {
        var enabled = new Land(denied.id(), owner, denied.name(), Instant.EPOCH,
                MemberPermissions.FULL, LandProtectionSettings.DEFAULT);
        for (var target : ClaimBlockAccess.Target.values()) {
            assertFalse(PlayerClaimInteractionAccess.allowed(other, enabled, MemberPermissions.NONE, false, target));
        }
    }

    @Test void allowedDoorsDoNotGrantMemberBuildOrContainerRights() {
        var enabled = new Land(denied.id(), owner, denied.name(), Instant.EPOCH,
                MemberPermissions.FULL, LandProtectionSettings.DEFAULT);
        var member = new MemberPermissions(false, false, true);
        assertTrue(PlayerClaimInteractionAccess.allowed(other, enabled, member, true, DOOR));
        assertTrue(PlayerClaimInteractionAccess.allowed(other, enabled, member, true, CONTROL));
        assertFalse(PlayerClaimInteractionAccess.allowed(other, enabled, member, true, BUILD));
        assertFalse(PlayerClaimInteractionAccess.allowed(other, enabled, member, true, CONTAINER));
    }

    @Test void transferringOwnershipTransfersOwnerAccess() {
        var transferred = new Land(denied.id(), other, denied.name(), Instant.EPOCH,
                denied.memberPermissions(), denied.protectionSettings());
        assertTrue(PlayerClaimInteractionAccess.allowed(other, transferred, MemberPermissions.NONE, false, DOOR));
        assertFalse(PlayerClaimInteractionAccess.allowed(owner, transferred, MemberPermissions.NONE, false, DOOR));
    }

    @Test void aMemberWithNoIndividualGrantsCanStillUseDoorAndControlWhenAllowedByLand() {
        var enabled = new Land(denied.id(), owner, denied.name(), Instant.EPOCH,
                MemberPermissions.NONE, LandProtectionSettings.DEFAULT);
        assertTrue(PlayerClaimInteractionAccess.allowed(other, enabled, MemberPermissions.NONE, true, DOOR));
        assertTrue(PlayerClaimInteractionAccess.allowed(other, enabled, MemberPermissions.NONE, true, CONTROL));
        assertFalse(PlayerClaimInteractionAccess.allowed(other, enabled, MemberPermissions.NONE, true, CONTAINER));
    }

    @Test void landPvpRequiresMembershipAndTheLandPvpSetting() {
        var enabled = new Land(denied.id(), owner, denied.name(), Instant.EPOCH,
                MemberPermissions.NONE, denied.protectionSettings().with(LandProtectionSettings.Setting.MEMBER_PVP, true));
        assertTrue(PlayerClaimInteractionAccess.pvpAllowed(enabled, true, true));
        assertFalse(PlayerClaimInteractionAccess.pvpAllowed(enabled, true, false));
        assertFalse(PlayerClaimInteractionAccess.pvpAllowed(enabled, false, true));
        assertFalse(PlayerClaimInteractionAccess.pvpAllowed(denied, true, true));
    }
}
