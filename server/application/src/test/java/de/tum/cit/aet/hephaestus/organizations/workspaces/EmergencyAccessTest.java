package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class EmergencyAccessTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private final Workspace team = WorkspaceTestFixtures.activeWorkspace("team");

    @Test
    void accessExpiresAtOneHourAndEndingItEarlierKeepsTheRecord() {
        team.setId(7L);
        var grant = new EmergencyAccess(team, 3, "  Repair access after a lockout  ", NOW);
        assertThat(grant.active(NOW.minusSeconds(1))).isFalse();
        assertThat(grant.active(NOW)).isTrue();
        assertThat(grant.active(NOW.plusSeconds(3599))).isTrue();
        assertThat(grant.active(NOW.plusSeconds(3600))).isFalse();
        grant.end(NOW.plusSeconds(20));
        grant.end(NOW.plusSeconds(45));
        assertThat(grant.active(NOW.plusSeconds(21))).isFalse();
        assertThat(grant.getEndedAt()).isEqualTo(NOW.plusSeconds(20));
        assertThat(grant.getWorkspaceId()).isEqualTo(7L);
        assertThat(grant.getInstanceAdminId()).isEqualTo(3L);
        assertThat(grant.getReason()).isEqualTo("Repair access after a lockout");
    }

    @Test
    void refusesAMissingOrOversizeReason() {
        team.setId(7L);
        assertThatThrownBy(() -> new EmergencyAccess(team, 3, "  ", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmergencyAccess(team, 3, "a".repeat(501), NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
