package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class ConnectionErasuresTest extends BaseUnitTest {
    private static final IntegrationRef REF = new IntegrationRef(IntegrationKind.OUTLINE, 7L, "team", 55L);

    private final List<String> steps = new ArrayList<>();
    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private final Owner results = new Owner("results", ConnectionDataErasure.Rows.DERIVED, IntegrationKind.OUTLINE);
    private final Owner documents = new Owner("documents", ConnectionDataErasure.Rows.SOURCE, IntegrationKind.OUTLINE);
    private final Owner messages = new Owner("messages", ConnectionDataErasure.Rows.SOURCE, IntegrationKind.SLACK);

    /** The beans come in another order than the erasure needs. */
    @Test
    void shouldHoldEveryOwnerThenFenceThenEraseTheResultsBeforeTheirSources() {
        erasures(List.of(IntegrationKind.OUTLINE), documents, messages, results).erase(REF);

        assertThat(steps)
                .containsExactly("hold results", "hold documents", "fence 7", "erase results", "erase documents");
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", 7L, "connectionId", 55L)));
    }

    @Test
    void shouldRecordNothingWhenTheLastOwnerFails() {
        documents.failure = new IllegalStateException("the documents stay");
        var erasures = erasures(List.of(IntegrationKind.OUTLINE), documents, results);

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

    private ConnectionErasures erasures(List<IntegrationKind> connectable, Owner... owners) {
        var beans = new StaticListableBeanFactory();
        for (int i = 0; i < owners.length; i++) beans.addBean("owner" + i, owners[i]);
        for (IntegrationKind kind : connectable) {
            var strategy = mock(ConnectionStrategy.class);
            when(strategy.kind()).thenReturn(kind);
            beans.addBean("strategy" + kind, strategy);
        }
        var fence = new ConversationContextLocks() {
            @Override
            public void exclude(Collection<Long> workspaceIds) {
                workspaceIds.forEach(id -> steps.add("fence " + id));
            }

            @Override
            public void requireExcluded(long workspaceId) {}
        };
        return new ConnectionErasures(
                beans.getBeanProvider(ConnectionDataErasure.class),
                beans.getBeanProvider(ConnectionStrategy.class),
                fence,
                journal);
    }

    private final class Owner implements ConnectionDataErasure {
        private final String name;
        private final Rows rows;
        private final IntegrationKind kind;
        private @Nullable RuntimeException failure;

        private Owner(String name, Rows rows, IntegrationKind kind) {
            this.name = name;
            this.rows = rows;
            this.kind = kind;
        }

        @Override
        public boolean covers(IntegrationKind candidate) {
            return candidate == kind;
        }

        @Override
        public Rows rows() {
            return rows;
        }

        @Override
        public void hold(IntegrationRef ref) {
            steps.add("hold " + name);
        }

        @Override
        public void erase(IntegrationRef ref) {
            if (failure != null) throw failure;
            steps.add("erase " + name);
        }
    }
}
