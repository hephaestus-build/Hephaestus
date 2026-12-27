package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.adapter.ConfiguredOrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofState;
import de.tum.cit.aet.hephaestus.workspaces.spi.VisibilityClass;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RepositoryReadersMeterTest {

    private static final String LISTED = "acme/listed";
    private static final String KEPT_OUT = "acme/kept-out";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final RepositoryToMonitorRepository monitors = mock(RepositoryToMonitorRepository.class);

    @Test
    void shouldNotReportTheWaitOfARepositoryThatTheSyncListsKeepOut() {
        measure(Set.of(LISTED), pending(KEPT_OUT, 9), proven(KEPT_OUT, 8));

        assertThat(waitingSeconds()).isNaN();
    }

    @Test
    void shouldReportTheMissedRenewalBehindALongerWaitThatTheSyncListsExplain() {
        measure(Set.of(LISTED), pending(KEPT_OUT, 9), proven(LISTED, 2));

        assertThat(waitingSeconds()).isCloseTo((double) Duration.ofDays(2).toSeconds(), within(60.0));
    }

    @Test
    void shouldReportEveryWaitWhenNoSyncListIsSet() {
        measure(Set.of(), pending(KEPT_OUT, 9), proven(LISTED, 2));

        assertThat(waitingSeconds()).isCloseTo((double) Duration.ofDays(9).toSeconds(), within(60.0));
    }

    @Test
    void shouldReportNoWaitOfAFailedProofOrOfAWorkspaceThatIsNotActive() {
        measure(
                Set.of(),
                proof(WorkspaceStatus.ACTIVE, LISTED, ProofState.FAILED, ProofReason.RESOURCE_UNAVAILABLE, 9),
                proof(WorkspaceStatus.SUSPENDED, LISTED, ProofState.PENDING, ProofReason.AWAITING_READERS, 9));

        assertThat(waitingSeconds()).isNaN();
    }

    @Test
    void shouldStillCountARepositoryThatTheSyncListsKeepOutByItsProof() {
        measure(Set.of(LISTED), pending(KEPT_OUT, 9), pending(LISTED, 2), proven(LISTED, 1));

        assertThat(count(ProofState.PENDING)).isEqualTo(2);
        assertThat(count(ProofState.PROVEN)).isEqualTo(1);
    }

    private void measure(Set<String> allowedRepositories, MonitoredReadersProof... proofs) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters())
                .thenReturn(new SyncSchedulerProperties.FilterProperties(Set.of(), allowedRepositories));
        when(monitors.findReadersProofs()).thenReturn(List.of(proofs));
        new RepositoryReadersMeter(
                        monitors,
                        new WorkspaceScopeFilter(properties, new ConfiguredOrganizationFilter(properties), List.of()),
                        registry)
                .measure();
    }

    private double waitingSeconds() {
        return registry.get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS_WAITING)
                .gauge()
                .value();
    }

    private double count(ProofState state) {
        return registry.get(MonitoredRepositoryMetrics.MONITORED_REPOSITORY_READERS)
                .tag("proof_state", state.name())
                .gauge()
                .value();
    }

    private static MonitoredReadersProof pending(String repository, int days) {
        return proof(WorkspaceStatus.ACTIVE, repository, ProofState.PENDING, ProofReason.AWAITING_READERS, days);
    }

    private static MonitoredReadersProof proven(String repository, int days) {
        return proof(WorkspaceStatus.ACTIVE, repository, ProofState.PROVEN, ProofReason.PUBLIC_ON_PROVIDER, days);
    }

    /** The other time of the row is much older, so that a test sees when the meter reads the wrong one. */
    private static MonitoredReadersProof proof(
            WorkspaceStatus workspace, String repository, ProofState state, ProofReason reason, int days) {
        Instant since = Instant.now().minus(Duration.ofDays(days));
        Instant other = since.minus(Duration.ofDays(400));
        boolean proven = state == ProofState.PROVEN;
        return new MonitoredReadersProof(
                workspace.name(),
                "acme",
                repository,
                (proven ? VisibilityClass.WORKSPACE : VisibilityClass.UNPROVEN).name(),
                state.name(),
                reason.name(),
                proven ? other : since,
                proven ? since : other);
    }
}
