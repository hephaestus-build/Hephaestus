package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RecoveryWorkspaceStepsTest extends BaseUnitTest {
    @Test
    void bindsEachProjectStopToItsOwnWorkspaceAndReleasesItAfterReplay() {
        var purges = mock(RestoredWorkspacePurges.class);
        var repositories = mock(RestoredRepositoryRemovals.class);
        var steps = new RecoveryWorkspaceSteps(purges, mock(), repositories, mock(), mock());
        var through = Instant.parse("2026-01-03T00:05:00Z");
        var facts = new ArrayList<Replay>();
        var owners = new ArrayList<Long>();
        for (long workspace : List.of(17L, 19L)) {
            when(purges.holds(workspace)).thenReturn(true);
            when(repositories.removeStoppedProjectAgain(workspace, 11L, 12L, 13L, 14L, through))
                    .thenAnswer(invocation -> {
                        owners.add(OrganizationJobs.currentWorkspace().orElseThrow());
                        return true;
                    });
            facts.add(new Replay(
                    UUID.randomUUID(),
                    PrivacyJournalKind.REPOSITORY_REMOVED,
                    Map.of(
                            "workspaceId",
                            workspace,
                            "repositoryId",
                            11L,
                            "itemId",
                            12L,
                            "nativeId",
                            13L,
                            "connectionId",
                            14L,
                            "copiesErasedThrough",
                            through),
                    null,
                    null));
        }
        assertThat(steps.reapply(facts, Instant.EPOCH)).isZero();
        assertThat(owners).containsExactly(17L, 19L);
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
    }
}
