package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static de.tum.cit.aet.hephaestus.context.entities.items.conformance.ConnectedManifestContractTest.WORKSPACE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.entities.events.DeclaredItemEventCoverage;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventHandlerRegistry;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Connected tools opt into webhook tests independently of their ability to read or place a copy. */
interface EventIntakeContract {
    IntegrationManifest manifest();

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
        var key = new EventTypeKey(manifest.kind(), delivery.eventType());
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
        var connections = mock(ConnectionStatus.class);
        var coverage = new DeclaredItemEventCoverage(new IntegrationManifestRegistry(List.of(manifest)), connections);
        when(connections.hasActive(WORKSPACE, manifest.kind())).thenReturn(true, false);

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
