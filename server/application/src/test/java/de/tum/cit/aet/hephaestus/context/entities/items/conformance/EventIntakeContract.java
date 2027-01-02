package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventHandlerRegistry;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Connected tools opt into webhook tests independently of their ability to read or place a copy. */
interface EventIntakeContract {
    IntegrationManifest manifest();

    Webhook webhook();

    record Webhook(SubjectParser parser, String subject, String eventType) {}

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
}
