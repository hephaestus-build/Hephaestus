package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static de.tum.cit.aet.hephaestus.integration.core.conformance.ConnectedManifestContractTest.WORKSPACE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.consumer.IntegrationMessageDispatcher;
import de.tum.cit.aet.hephaestus.integration.core.framework.DeclaredItemEventCoverage;
import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.integration.core.handler.IntegrationMessageHandlerRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.Capability;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.EventTypeKey;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubjectParser;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Connected tools opt into webhook tests independently of their ability to read or place a copy. */
interface EventIntakeContract {
    IntegrationManifest manifest();

    List<ItemDescriptor> descriptors();

    Connection activeConnection(long id);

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
    default void shouldCoverOnlyDeclaredReviewEventsWhileConnected() {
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
}
