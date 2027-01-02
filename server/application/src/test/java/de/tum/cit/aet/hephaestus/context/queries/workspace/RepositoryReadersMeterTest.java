package de.tum.cit.aet.hephaestus.context.queries.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.access.spi.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.context.access.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.context.sync.workspace.metrics.MonitoredRepositoryMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.VisibilityClass;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofState;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("unit")
class RepositoryReadersMeterTest {

    private static final String LISTED = "acme/listed";
    private static final String KEPT_OUT = "acme/kept-out";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ToolRepositoryAccess tool = mock(ToolRepositoryAccess.class);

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
                proof(1L, LISTED, ProofState.FAILED, ProofReason.RESOURCE_UNAVAILABLE, 9),
                proof(2L, LISTED, ProofState.PENDING, ProofReason.AWAITING_READERS, 9));

        assertThat(waitingSeconds()).isNaN();
    }

    @Test
    void shouldIgnoreAnEndedConnectionsWaitWhenAnotherSourceStillReadsTheSamePath() {
        measure(
                Set.of(),
                proof(1L, 15L, LISTED, ProofState.PENDING, ProofReason.AWAITING_READERS, 9),
                pending(LISTED, 2));
        assertThat(waitingSeconds()).isCloseTo((double) Duration.ofDays(2).toSeconds(), within(60.0));
    }

    @Test
    void shouldStillCountARepositoryThatTheSyncListsKeepOutByItsProof() {
        measure(Set.of(LISTED), pending(KEPT_OUT, 9), pending(LISTED, 2), proven(LISTED, 1));

        assertThat(count(ProofState.PENDING)).isEqualTo(2);
        assertThat(count(ProofState.PROVEN)).isEqualTo(1);
    }

    private void measure(Set<String> allowedRepositories, MonitoredReadersProof... proofs) {
        SyncSchedulerProperties properties = mock(SyncSchedulerProperties.class);
        when(properties.filters()).thenReturn(new SyncSchedulerProperties.FilterProperties(allowedRepositories));
        when(tool.proofs(1L)).thenReturn(List.of(proofs));
        var organizations = GaugeFixtures.organizations();
        when(organizations.workspaces()).thenReturn(List.of(1L));
        var accounts = mock(WorkspaceProviderAccounts.class);
        when(accounts.activeSourceAccounts()).thenReturn(List.of(new SourceAccount(1L, "acme")));
        var sources = mock(ConnectionStatus.class);
        when(sources.activeSourcePaths()).thenReturn(Map.of(11L, "acme", 12L, "acme"));
        new RepositoryReadersMeter(
                        organizations,
                        List.of(tool),
                        accounts,
                        sources,
                        new WorkspaceScopeFilter(properties),
                        new TransactionTemplate(mock(PlatformTransactionManager.class)),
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
        return proof(1L, repository, ProofState.PENDING, ProofReason.AWAITING_READERS, days);
    }

    private static MonitoredReadersProof proven(String repository, int days) {
        return proof(1L, repository, ProofState.PROVEN, ProofReason.PUBLIC_ON_PROVIDER, days);
    }

    /** The other time of the row is much older, so that a test sees when the meter reads the wrong one. */
    private static MonitoredReadersProof proof(
            long workspaceId, String repository, ProofState state, ProofReason reason, int days) {
        return proof(workspaceId, workspaceId + 10, repository, state, reason, days);
    }

    private static MonitoredReadersProof proof(
            long workspaceId, long connectionId, String repository, ProofState state, ProofReason reason, int days) {
        Instant since = Instant.now().minus(Duration.ofDays(days));
        Instant other = since.minus(Duration.ofDays(400));
        boolean proven = state == ProofState.PROVEN;
        return new MonitoredReadersProof(
                workspaceId,
                connectionId,
                repository,
                (proven ? VisibilityClass.WORKSPACE : VisibilityClass.UNPROVEN).name(),
                state.name(),
                reason.name(),
                proven ? other : since,
                proven ? since : other);
    }
}
