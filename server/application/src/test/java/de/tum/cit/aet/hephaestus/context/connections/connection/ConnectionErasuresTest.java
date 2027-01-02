package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.OpenProviderEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.Ordered;
import org.springframework.test.util.ReflectionTestUtils;

class ConnectionErasuresTest extends BaseUnitTest {
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 7L, "team", 55L);

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final ConnectionAuditRepository audits = mock(ConnectionAuditRepository.class);
    private final WorkspaceSummaryQuery workspaces = mock(WorkspaceSummaryQuery.class);
    private final List<String> steps = new ArrayList<>();
    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private final Owner results = new Owner("results", ConnectionDataErasure.Rows.DERIVED, IntegrationKind.OUTLINE);
    private final Owner documents = new Owner("documents", ConnectionDataErasure.Rows.SOURCE, IntegrationKind.OUTLINE);
    private final Owner messages = new Owner("messages", ConnectionDataErasure.Rows.SOURCE, IntegrationKind.SLACK);

    /** The beans come in another order than the erasure needs. */
    @Test
    void shouldHoldEveryOwnerThenFenceThenEraseTheResultsBeforeTheirSources() {
        var answers = new Owner("answers", ConnectionDataErasure.Rows.DERIVED, IntegrationKind.OUTLINE);
        results.order = 1;
        answers.order = 2;

        erasures(List.of(), documents, messages, answers, results).erase(REF);

        assertThat(steps)
                .containsExactly(
                        "hold results",
                        "hold answers",
                        "hold documents",
                        "fence 7",
                        "erase results",
                        "erase answers",
                        "erase documents");
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", 7L, "connectionId", 55L)));
    }

    @Test
    void shouldRecordNothingWhenTheLastOwnerFails() {
        documents.failure = new IllegalStateException("the documents stay");
        var erasures = erasures(List.of(), documents, results);

        assertThatThrownBy(() -> erasures.erase(REF)).hasMessage("the documents stay");

        assertThat(journal.facts()).isEmpty();
    }

    @Test
    void shouldRefuseToStartWhenNobodyErasesTheDataOfAToolThatTheServerConnects() {
        assertThatThrownBy(() -> erasures(List.of(IntegrationKind.SLACK), documents, messages, results)
                        .afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK")
                .hasMessageContaining("DERIVED");
        assertThatThrownBy(() ->
                        erasures(List.of(IntegrationKind.OUTLINE), results).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OUTLINE")
                .hasMessageContaining("SOURCE");
    }

    /** An admin reads the lists in the order of the categories, not in the order of the erasure. */
    @Test
    void shouldNameWhatEveryOwnerErasesAndKeeps() {
        var effects = erasures(List.of(IntegrationKind.OUTLINE), results, documents, messages)
                .effects(IntegrationKind.OUTLINE, Set.of(ProviderStep.REVOKE_API_KEY));

        assertThat(effects)
                .isEqualTo(new DisconnectEffects(
                        List.of(Erased.DOCUMENTS, Erased.PRACTICE_CHECKS),
                        List.of(
                                Kept.PROVIDER_CONTENT,
                                Kept.WORKSPACE,
                                Kept.CONVERSATIONS,
                                Kept.REVIEW_RECORDS,
                                Kept.CONNECTION_HISTORY,
                                Kept.SHARED_WORK),
                        List.of(ProviderStep.REVOKE_API_KEY)));
    }

    @Test
    void shouldMatchTheStoredKeyToTheDisconnectStrategyAndOwners() {
        var declared = new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");
        var erasures = erasures(
                List.of(declared),
                new Owner("results", ConnectionDataErasure.Rows.DERIVED, declared),
                new Owner("documents", ConnectionDataErasure.Rows.SOURCE, declared));

        assertThat(erasures.effects(IntegrationKind.fromName("QUILLROOM"), false, false, false)
                        .orElseThrow()
                        .atProvider())
                .containsExactly(ProviderStep.REVOKE_ACCESS_TOKEN);
    }

    @Test
    void shouldLeaveAStepAtTheProviderOnlyForAConnectionThatStillRuns() {
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), results, documents, messages);

        assertThat(erasures.effects(IntegrationKind.OUTLINE, false, false, false)
                        .orElseThrow()
                        .atProvider())
                .containsExactly(ProviderStep.REVOKE_ACCESS_TOKEN);
        assertThat(erasures.effects(IntegrationKind.OUTLINE, false, false, true)
                        .orElseThrow()
                        .atProvider())
                .as("the disconnect revokes the token")
                .isEmpty();
        assertThat(erasures.effects(IntegrationKind.OUTLINE, true, false, false)
                        .orElseThrow()
                        .atProvider())
                .isEmpty();
        assertThat(erasures.effects(IntegrationKind.SLACK, false, false, false))
                .as("an integration that is turned off")
                .isEmpty();
    }

    @Test
    void shouldRefuseToStartWhenTwoOwnersEraseTheSameRows() {
        assertThatThrownBy(() -> erasures(List.of(IntegrationKind.OUTLINE), documents, documents, results)
                        .afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class);
    }

    /** A server can be built without a tool, and a worker connects none. */
    @Test
    void shouldStartWhenEveryConnectedToolHasItsOwners() {
        assertThatCode(() -> erasures(List.of(IntegrationKind.OUTLINE), documents, messages, results)
                        .afterSingletonsInstantiated())
                .doesNotThrowAnyException();
        assertThatCode(() -> erasures(List.of()).afterSingletonsInstantiated()).doesNotThrowAnyException();
    }

    @Test
    void shouldEraseADueConnectionOnceAndClearItsDate() {
        var ended = ended(NOW);
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), documents, results);

        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.DONE);
        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.SKIPPED);

        assertThat(steps)
                .filteredOn(step -> step.startsWith("erase"))
                .containsExactly("erase results", "erase documents");
        assertThat(ended.getEraseAfter()).isNull();
        var audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(audits).save(audit.capture());
        assertThat(audit.getValue().getEventType()).isEqualTo("DATA_ERASED");
    }

    @Test
    void shouldEraseNothingBeforeTheDateOrAfterAReconnect() {
        var ended = outline(55L);
        ConnectionFixtures.removeAndKeepData(ended, NOW.plusSeconds(1));
        when(connections.findByIdAndWorkspaceId(55L, 7L)).thenReturn(Optional.of(ended));
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), documents, results);
        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.SKIPPED);

        ConnectionFixtures.reachState(ended, ConnectionState.ACTIVE);
        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.SKIPPED);

        assertThat(steps).isEmpty();
        verifyNoInteractions(audits);
    }

    @Test
    void shouldKeepTheSourcesUntilBothDerivedOwnersFinishAndTheDateUntilTheSourceFinishes() {
        var ended = ended(NOW);
        var answers = new Owner("answers", ConnectionDataErasure.Rows.DERIVED, IntegrationKind.OUTLINE);
        answers.batchesLeft = 2;
        documents.batchesLeft = 2;
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), documents, results, answers);

        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.MORE);
        assertThat(steps)
                .containsExactly(
                        "hold results", "fence 7", "erase results", "hold answers", "fence 7", "erase answers");
        assertThat(ended.getEraseAfter()).isEqualTo(NOW);

        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.MORE);
        assertThat(steps).endsWith("hold documents", "fence 7", "erase documents");
        assertThat(ended.getEraseAfter()).isEqualTo(NOW);
        assertThat(journal.facts()).isEmpty();
        verifyNoInteractions(audits);

        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.DONE);
        assertThat(ended.getEraseAfter()).isNull();
        assertThat(journal.facts()).hasSize(1);
    }

    @Test
    void shouldFinishEveryBatchDuringAPurgeOrRestore() {
        results.batchesLeft = 2;
        documents.batchesLeft = 2;

        erasures(List.of(), documents, results).erase(REF);

        assertThat(steps)
                .containsExactly(
                        "hold results",
                        "hold documents",
                        "fence 7",
                        "erase results",
                        "erase results",
                        "erase documents",
                        "erase documents");
        assertThat(journal.facts()).hasSize(1);
    }

    @Test
    void shouldStartAgainWithDerivedRowsWhenAnotherPassFinishedAndTheConnectionEndedAgain() {
        var first = ended(NOW);
        var next = outline(55L);
        ConnectionFixtures.reachState(next, ConnectionState.DISCONNECTED);
        ConnectionFixtures.reachState(next, ConnectionState.ACTIVE);
        ConnectionFixtures.removeAndKeepData(next, NOW);
        when(connections.findByIdAndWorkspaceId(55L, 7L))
                .thenReturn(Optional.of(first))
                .thenReturn(Optional.of(first))
                .thenReturn(Optional.of(next));
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), documents, results);

        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.SKIPPED);
        assertThat(steps).containsExactly("hold results", "fence 7", "erase results");
        assertThat(next.getEraseAfter()).isEqualTo(NOW);
        assertThat(journal.facts()).isEmpty();

        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.DONE);
        assertThat(next.getEraseAfter()).isNull();
    }

    @Test
    void shouldStayDueWhenAnOwnerFails() {
        var ended = ended(NOW);
        documents.failure = new IllegalStateException("the documents stay");
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), documents, results);

        assertThatThrownBy(() -> erasures.eraseDue(7L, 55L)).hasMessage("the documents stay");

        assertThat(ended.getEraseAfter()).isEqualTo(NOW);
        verifyNoInteractions(audits);
    }

    /** Connect refuses while an erasure is due, so this protects only the data of a race. */
    @Test
    void shouldNotEraseTheDataOfALiveConnectionOfTheSameTool() {
        var ended = new Connection(7L, IntegrationKind.SLACK, new SlackConfig("team", null, null));
        ReflectionTestUtils.setField(ended, "id", 55L);
        ended(ended, NOW);
        when(connections.findViewsByWorkspaceId(7L))
                .thenReturn(List.of(
                        new ConnectionView(55L, IntegrationKind.SLACK, ConnectionState.DISCONNECTED, "team", null),
                        new ConnectionView(56L, IntegrationKind.SLACK, ConnectionState.ACTIVE, "team", null)));
        var answers = new Owner("answers", ConnectionDataErasure.Rows.DERIVED, IntegrationKind.SLACK);
        var erasures = erasures(List.of(IntegrationKind.SLACK), answers, messages);

        assertThatThrownBy(() -> erasures.eraseDue(7L, 55L)).hasMessageContaining("live connection");
        assertThatThrownBy(() -> erasures.erase(ended.toRef())).hasMessageContaining("live connection");

        assertThat(steps).isEmpty();
        assertThat(ended.getEraseAfter()).isEqualTo(NOW);
    }

    @Test
    void shouldEraseTheDueSourceWithoutReadingOtherConnections() {
        var kind = IntegrationKind.GITHUB;
        var source = new Connection(7L, kind, new GitHubPatConfig(null));
        ReflectionTestUtils.setField(source, "id", 55L);
        ended(source, NOW);
        var derived = new Owner("results", ConnectionDataErasure.Rows.DERIVED, kind);
        var mirror = new Owner("mirror", ConnectionDataErasure.Rows.SOURCE, kind);

        var erasures = erasures(List.of(kind), derived, mirror);
        assertThat(erasures.eraseDue(7L, 55L)).isEqualTo(ConnectionErasures.Outcome.DONE);
        verify(connections, never()).findViewsByWorkspaceId(7L);
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", 7L, "connectionId", 55L)));
    }

    private Connection ended(Instant eraseAfter) {
        return ended(outline(55L), eraseAfter);
    }

    private Connection ended(Connection connection, Instant eraseAfter) {
        ConnectionFixtures.removeAndKeepData(connection, eraseAfter);
        when(workspaces.findStateForUpdate(7L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(7L, "test", "ACTIVE", true)));
        when(connections.findAndLockLifecycleConnection(55L, 7L)).thenReturn(Optional.of(55L));
        when(connections.findByIdAndWorkspaceId(55L, 7L)).thenReturn(Optional.of(connection));
        return connection;
    }

    private static Connection outline(long id) {
        var connection =
                new Connection(7L, IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example.test", "team"));
        ReflectionTestUtils.setField(connection, "id", id);
        return connection;
    }

    private ConnectionErasures erasures(List<IntegrationKind> connectable, Owner... owners) {
        var beans = new StaticListableBeanFactory();
        for (int i = 0; i < owners.length; i++) beans.addBean("owner" + i, owners[i]);
        for (IntegrationKind kind : connectable) {
            var strategy = mock(ConnectionStrategy.class);
            lenient().when(strategy.kind()).thenReturn(kind);
            lenient().when(strategy.stepsAfterDisconnect(false)).thenReturn(Set.of(ProviderStep.REVOKE_ACCESS_TOKEN));
            beans.addBean("strategy" + kind, strategy);
        }
        var fence = new ConversationContextLocks() {
            @Override
            public void exclude(Collection<Long> workspaceIds) {
                workspaceIds.forEach(id -> steps.add("fence " + id));
            }

            @Override
            public boolean tryExclude(long workspaceId) {
                throw new UnsupportedOperationException("A disconnect waits for the fence");
            }

            @Override
            public void requireExcluded(long workspaceId) {}
        };
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        return new ConnectionErasures(
                mock(OwnerScope.class),
                beans.getBeanProvider(ConnectionDataErasure.class),
                beans.getBeanProvider(ConnectionStrategy.class),
                fence,
                journal,
                connections,
                new ConnectionErasureStep(
                        workspaces,
                        connections,
                        fence,
                        journal,
                        new ConnectionChangeLogWriter(connections, audits),
                        mock(OpenProviderEvents.class),
                        clock,
                        mock(),
                        TestTool.catalog()),
                clock);
    }

    @Test
    void repeatsOutsideInTheWorkspaceOfTheRestoredConnection() {
        erasures(List.of(), documents, results).repeatOutside(REF, NOW);
        assertThat(steps).containsExactlyInAnyOrder("repeat results", "repeat documents");
    }

    private final class Owner implements ConnectionDataErasure, Ordered {
        private final String name;
        private final Rows rows;
        private final IntegrationKind kind;
        private @Nullable RuntimeException failure;
        private int batchesLeft = 1;
        private int order = Ordered.LOWEST_PRECEDENCE;

        private Owner(String name, Rows rows, IntegrationKind kind) {
            this.name = name;
            this.rows = rows;
            this.kind = kind;
        }

        @Override
        public boolean covers(IntegrationKind candidate) {
            return candidate.equals(kind);
        }

        @Override
        public int getOrder() {
            return order;
        }

        @Override
        public Rows rows() {
            return rows;
        }

        @Override
        public Set<Erased> erases(IntegrationKind candidate) {
            return rows == Rows.DERIVED ? Set.of(Erased.PRACTICE_CHECKS) : Set.of(Erased.DOCUMENTS);
        }

        @Override
        public Set<Kept> keeps(IntegrationKind candidate) {
            return rows == Rows.DERIVED ? Set.of(Kept.REVIEW_RECORDS) : Set.of(Kept.SHARED_WORK);
        }

        @Override
        public void repeatOutside(WorkspaceConnectionRef ref, Instant at) {
            assertThat(OrganizationJobs.currentWorkspace()).contains(ref.workspaceId());
            steps.add("repeat " + name);
        }

        @Override
        public void hold(WorkspaceConnectionRef ref) {
            assertThat(OrganizationJobs.currentWorkspace()).contains(ref.workspaceId());
            steps.add("hold " + name);
        }

        @Override
        public ErasureProgress erase(WorkspaceConnectionRef ref) {
            assertThat(OrganizationJobs.currentWorkspace()).contains(ref.workspaceId());
            if (failure != null) throw failure;
            steps.add("erase " + name);
            return --batchesLeft > 0 ? ErasureProgress.MORE : ErasureProgress.DONE;
        }
    }
}
