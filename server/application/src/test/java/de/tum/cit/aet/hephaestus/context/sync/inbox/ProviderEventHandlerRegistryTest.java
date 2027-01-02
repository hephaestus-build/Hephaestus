package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ProviderEventHandlerRegistryTest extends BaseUnitTest {

    @Test
    void emptyHandlerListProducesEmptyRegistry() {
        ProviderEventHandlerRegistry registry = new ProviderEventHandlerRegistry(List.of());

        assertThat(registry.handlerCount()).isZero();
        assertThat(registry.resolve(new EventTypeKey(IntegrationKind.GITHUB, "repository.push")))
                .isEmpty();
    }

    @Test
    void singleHandlerIsRegisteredAndResolvable() {
        StubHandler githubPush = new StubHandler(new EventTypeKey(IntegrationKind.GITHUB, "repository.push"));
        ProviderEventHandlerRegistry registry = new ProviderEventHandlerRegistry(List.of(githubPush));

        assertThat(registry.handlerCount()).isEqualTo(1);
        assertThat(registry.resolve(new EventTypeKey(
                        IntegrationKind.fromName(githubPush.tool().toUpperCase(Locale.ROOT)), githubPush.eventName())))
                .contains(githubPush);
    }

    @Test
    void twoHandlersWithDistinctKeysCoexist() {
        StubHandler githubPush = new StubHandler(new EventTypeKey(IntegrationKind.GITHUB, "repository.push"));
        StubHandler gitlabMr = new StubHandler(new EventTypeKey(IntegrationKind.GITLAB, "merge_request"));
        ProviderEventHandlerRegistry registry = new ProviderEventHandlerRegistry(List.of(githubPush, gitlabMr));

        assertThat(registry.handlerCount()).isEqualTo(2);
        assertThat(registry.resolve(new EventTypeKey(
                        IntegrationKind.fromName(githubPush.tool().toUpperCase(Locale.ROOT)), githubPush.eventName())))
                .contains(githubPush);
        assertThat(registry.resolve(new EventTypeKey(
                        IntegrationKind.fromName(gitlabMr.tool().toUpperCase(Locale.ROOT)), gitlabMr.eventName())))
                .contains(gitlabMr);
        // Mismatched (kind, eventType) keys never confuse the lookup:
        assertThat(registry.resolve(new EventTypeKey(IntegrationKind.GITHUB, "merge_request")))
                .isEmpty();
        assertThat(registry.resolve(new EventTypeKey(IntegrationKind.GITLAB, "repository.push")))
                .isEmpty();
    }

    @Test
    void duplicateKeyFailsFastWithBothClassNames() {
        EventTypeKey shared = new EventTypeKey(IntegrationKind.SLACK, "message");
        StubHandler first = new StubHandler(shared);
        SecondStubHandler second = new SecondStubHandler(shared);

        assertThatThrownBy(() -> new ProviderEventHandlerRegistry(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(shared.toString())
                .hasMessageContaining(StubHandler.class.getName())
                .hasMessageContaining(SecondStubHandler.class.getName());
    }

    @Test
    void resolveWithNullKeyReturnsEmpty() {
        ProviderEventHandlerRegistry registry = new ProviderEventHandlerRegistry(List.of());

        assertThat(registry.resolve((EventTypeKey) null)).isEmpty();
    }

    private static class StubHandler implements EventHandler {

        private final EventTypeKey key;

        StubHandler(EventTypeKey key) {
            this.key = key;
        }

        @Override
        public String tool() {
            return key.kind().path();
        }

        @Override
        public String eventName() {
            return key.eventType();
        }

        @Override
        public Answer handle(Event delivery, EventSteps attempt) {
            // This test suite uses the handler only to register its tool and event name.
            return new Answer.Done();
        }
    }

    /** A distinct class so the duplicate-key message names BOTH offending types. */
    private static class SecondStubHandler implements EventHandler {

        private final EventTypeKey key;

        SecondStubHandler(EventTypeKey key) {
            this.key = key;
        }

        @Override
        public String tool() {
            return key.kind().path();
        }

        @Override
        public String eventName() {
            return key.eventType();
        }

        @Override
        public Answer handle(Event delivery, EventSteps attempt) {
            // no-op
            return new Answer.Done();
        }
    }
}
