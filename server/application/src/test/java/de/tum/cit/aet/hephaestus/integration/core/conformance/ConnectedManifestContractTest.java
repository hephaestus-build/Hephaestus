package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionQuery;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.consumer.IntegrationMessageDispatcher;
import de.tum.cit.aet.hephaestus.integration.core.framework.DeclaredItemEventCoverage;
import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.integration.core.handler.IntegrationMessageHandlerRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.Capability;
import de.tum.cit.aet.hephaestus.integration.core.spi.EventTypeKey;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.integration.core.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubjectParser;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A provider event, a workspace connection and permission to read an item answer different questions. */
abstract class ConnectedManifestContractTest extends IntegrationManifestContractTest {
    static final long WORKSPACE = 7L;
    static final long SOURCE = 23L;

    record Webhook(
            SubjectParser parser,
            String subject,
            String eventType,
            @Nullable ItemEventName reviewEvent) {}

    record Read(ItemSourceAccess access, ItemKind kind, Runnable withdraw) {}

    abstract Webhook webhook();

    abstract ConnectionConfig config();

    abstract String origin();

    abstract Read readableItem(Connection connection);

    Connection activeConnection(long id) {
        var connection =
                new Connection(TestEntities.workspace(WORKSPACE), manifest().kind(), "T1", config());
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connection;
    }

    @Test
    void shouldDispatchOnlyWithOneParserForTheDeclaredProvider() {
        var delivery = webhook();
        var manifest = manifest();
        assertThat(manifest.declaredCapabilities()).contains(Capability.WEBHOOK_INGEST);
        var key = new EventTypeKey(manifest.kind(), delivery.eventType());
        if (delivery.reviewEvent() != null) {
            assertThat(descriptors().stream()
                            .flatMap(descriptor -> descriptor.events().stream())
                            .filter(event -> event.name().equals(delivery.reviewEvent()))
                            .flatMap(event -> event.producedBy().stream()))
                    .as("the parsed route must produce the review event the manifest advertises")
                    .contains(key);
        }
        var handler = FixtureIntegration.handler(key);
        var registry = new IntegrationMessageHandlerRegistry(List.of(handler));
        var parser = delivery.parser();
        assertThat(new IntegrationMessageDispatcher(registry, List.of(parser)).dispatch(delivery.subject()))
                .contains(handler);
        assertThat(new IntegrationMessageDispatcher(registry, List.of()).dispatch(delivery.subject()))
                .isEmpty();
        assertThatThrownBy(() -> new IntegrationMessageDispatcher(registry, List.of(parser, parser)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate SubjectParser");
    }

    @Test
    void shouldCoverOnlyDeclaredReviewEventsWhileConnected() {
        var manifest = manifest();
        var connections = mock(ConnectionService.class);
        var coverage = new DeclaredItemEventCoverage(new IntegrationManifestRegistry(List.of(manifest)), connections);
        when(connections.findActive(WORKSPACE, manifest.kind()))
                .thenReturn(Optional.of(activeConnection(11L)))
                .thenReturn(Optional.empty());

        var event = webhook().reviewEvent();
        if (event == null) {
            // A scheduler can review a thread without a webhook raising a review event.
            assertThat(coverage.compiledCoverage()).isEmpty();
            assertThat(coverage.connectedCoverage(WORKSPACE)).isEmpty();
        } else {
            assertThat(coverage.raisedBy(event)).containsExactly(manifest.kind());
            assertThat(coverage.connectedCoverage(WORKSPACE)).contains(event);
            assertThat(coverage.connectedCoverage(WORKSPACE)).isEmpty();
            assertThat(coverage.compiledCoverage()).contains(event);
        }
    }

    @Test
    void shouldRecognizeOnlyTheActiveSourceInstanceInThisWorkspace() {
        var kind = manifest().kind();
        var rows = mock(ConnectionRepository.class);
        var query = new ConnectionQuery(rows);
        var row = new ConnectionRepository.WorkspaceConfigRow(WORKSPACE, kind, config());
        when(rows.findActiveWorkspaceConfigs(List.of(WORKSPACE))).thenReturn(List.of(row));
        when(rows.findActiveWorkspaceConfigs(List.of(WORKSPACE + 1))).thenReturn(List.of());

        assertThat(query.hasActiveSourceInstance(WORKSPACE, kind, origin())).isTrue();
        assertThat(query.hasActiveSourceInstance(WORKSPACE, kind, "https://other.example"))
                .isFalse();
        assertThat(query.hasActiveSourceInstance(WORKSPACE + 1, kind, origin())).isFalse();
    }

    @Test
    void shouldRecheckItemAccessForBothAudiencesWhileTheConnectionRemainsActive() {
        var connection = activeConnection(11L);
        var read = readableItem(connection);
        var item = new ItemRef(WORKSPACE, 17L, read.kind(), SOURCE, null, null);
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        assertThat(read.access().kinds())
                .isEqualTo(manifest().reviewContribution().observes());
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(item, purpose, audience))
                    .as("%s", audience)
                    .isTrue();
        }

        read.withdraw().run();

        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        for (var audience : SourceReadAudience.values()) {
            assertThat(read.access().permits(item, purpose, audience))
                    .as("%s", audience)
                    .isFalse();
        }
    }
}
