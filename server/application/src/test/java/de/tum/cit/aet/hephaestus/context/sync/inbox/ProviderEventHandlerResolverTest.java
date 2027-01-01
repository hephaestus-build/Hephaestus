package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress.SlackSubjectParser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProviderEventHandlerResolverTest extends BaseUnitTest {

    private static final ProviderEventSubjects ALL_PARSERS = new ProviderEventSubjects(
            List.of(new GitHubSubjectParser(), new GitLabSubjectParser(), new SlackSubjectParser()));

    @Test
    void githubSubjectWithoutHandlerReturnsEmpty() {
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of()), ALL_PARSERS);

        assertThat(resolver.dispatch("github.acme.foo.issues")).isEmpty();
        assertThat(resolver.claimableKeys()).isEmpty();
    }

    @Test
    void slackSubjectWithoutHandlerReturnsEmpty() {
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of()), ALL_PARSERS);

        assertThat(resolver.dispatch("slack.T0123.C456.message")).isEmpty();
    }

    @Test
    void gitlabSubjectWithoutHandlerReturnsEmpty() {
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of()), ALL_PARSERS);

        assertThat(resolver.dispatch("gitlab.acme~group.project.push")).isEmpty();
    }

    @Test
    void unknownPrefixReturnsEmpty() {
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of()), ALL_PARSERS);

        // All collapse to empty before any parser is consulted — the allow-list never reflects on input.
        assertThat(resolver.dispatch("bitbucket.foo")).isEmpty();
        assertThat(resolver.dispatch("bitbucket")).isEmpty();
        assertThat(resolver.dispatch("")).isEmpty();
        assertThat(resolver.dispatch("github")).isEmpty();
        assertThat(resolver.dispatch(".github.acme.foo.issues")).isEmpty();
    }

    @Test
    void malformedSubjectForKnownPrefixReturnsEmpty() {
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of()), ALL_PARSERS);

        // The prefix matches, but the parser rejects the structure — the dispatcher
        // must absorb the IllegalArgumentException and return empty so the consumer
        // can ACK rather than crash.
        assertThat(resolver.dispatch("github.acme.foo")).isEmpty(); // < 4 components
        assertThat(resolver.dispatch("slack.only.three")).isEmpty();
    }

    @Test
    void dispatchResolvesRegisteredHandler() {
        RecordingHandler handler = new RecordingHandler(new EventTypeKey(IntegrationKind.GITHUB, "repository.issues"));
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of(handler)), ALL_PARSERS);

        Optional<EventHandler> resolved = resolver.dispatch("github.acme.foo.issues");
        assertThat(resolved).contains(handler);
        assertThat(resolver.claimableKeys())
                .containsExactly(new EventTypeKey(
                        IntegrationKind.fromName(handler.tool().toUpperCase(Locale.ROOT)), handler.eventName()));
        assertThat(new ProviderEventHandlerResolver(
                                new ProviderEventHandlerRegistry(List.of(handler)),
                                new ProviderEventSubjects(List.of()))
                        .claimableKeys())
                .isEmpty();
    }

    @Test
    void dispatchSkipsHandlerThatDeclaresItselfDisabled() {
        // A handler whose feature flag is off reports isEnabled()=false; the dispatcher must
        // leave its accepted events queued for a server with the handler enabled.
        RecordingHandler disabled =
                new RecordingHandler(new EventTypeKey(IntegrationKind.GITHUB, "repository.issues"), false);
        ProviderEventHandlerResolver resolver =
                new ProviderEventHandlerResolver(new ProviderEventHandlerRegistry(List.of(disabled)), ALL_PARSERS);
        assertThat(resolver.claimableKeys()).isEmpty();

        assertThat(resolver.dispatch("github.acme.foo.issues")).isEmpty();
    }

    @Test
    void duplicateSubjectParserForSameKindFailsAtConstruction() {
        SubjectParser first = new GitHubSubjectParser();
        SubjectParser second = new GitHubSubjectParser();

        assertThatThrownBy(() -> new ProviderEventSubjects(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate SubjectParser")
                .hasMessageContaining("GITHUB")
                .hasMessageContaining(GitHubSubjectParser.class.getName());
    }

    private static class RecordingHandler implements EventHandler {

        private final EventTypeKey key;
        private final boolean enabled;

        RecordingHandler(EventTypeKey key) {
            this(key, true);
        }

        RecordingHandler(EventTypeKey key, boolean enabled) {
            this.key = key;
            this.enabled = enabled;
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
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public Answer handle(Event delivery, EventSteps attempt) {
            // No-op: these tests assert on dispatch resolution, not message handling.
            return new Answer.Done();
        }
    }
}
