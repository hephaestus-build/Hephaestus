package de.tum.cit.aet.hephaestus.work.conformance;

import static de.tum.cit.aet.hephaestus.work.conformance.ConnectedManifestContractTest.WORKSPACE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerRegistry;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.work.itemevent.DeclaredItemEventCoverage;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Connected tools opt into webhook tests independently of their ability to read or place a copy. */
interface EventIntakeContract {
    IntegrationManifest manifest();

    List<ItemDescriptor> descriptors();

    Webhook webhook();

    record Webhook(
            SubjectParser parser,
            String subject,
            String eventType,
            @Nullable ItemEventName reviewEvent) {}

    @Test
    default void shouldDispatchOnlyWithOneParserForTheDeclaredProvider() {
        var delivery = webhook();
        var manifest = manifest();
        assertThat(manifest.capabilities().declared()).contains(Capability.WEBHOOK_INGEST);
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
        var registry = new ProviderEventHandlerRegistry(List.of(handler));
        var parser = delivery.parser();
        assertThat(StoredEventHandling.dispatcher(registry, List.of(parser)).dispatch(delivery.subject()))
                .contains(handler);
        assertThat(StoredEventHandling.dispatcher(registry, List.of()).dispatch(delivery.subject()))
                .isEmpty();
        assertThatThrownBy(() -> StoredEventHandling.dispatcher(registry, List.of(parser, parser)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate SubjectParser");
    }

    @Test
    default void shouldCoverOnlyDeclaredReviewEventsWhileConnected() {
        var manifest = manifest();
        var connections = mock(ConnectionQueries.class);
        var coverage = new DeclaredItemEventCoverage(new IntegrationManifestRegistry(List.of(manifest)), connections);
        when(connections.findActive(WORKSPACE, manifest.kind()))
                .thenReturn(Optional.of(
                        new ConnectionQueries.ConnectionView(1, manifest.kind(), ConnectionState.ACTIVE, null, null)))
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
}
