package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubEventType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabEventType;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.webhook.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress.SlackSubjectParser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Mechanical dispatcher round-trip guard. For every committed webhook fixture whose event the system
 * <em>claims to handle</em>, the real routing pipeline
 * (fixture payload → subject deriver of the provider → {@code SubjectParser} → {@link EventTypeKey} →
 * handler-registry lookup) MUST resolve a registered handler. A key that no handler owns is
 * ACK-dropped silently at DEBUG by {@code ProviderEventConsumer} — an invisible data-loss bug. This
 * test makes that whole class fail loudly at build time and names the offending fixture.
 *
 * <p>Unlike per-side unit tests (deriver-only, parser-only), and unlike {@link SubjectGrammarRoundTripTest}
 * (which only proves the publisher subject falls under the consumer's <em>subscription filter</em>), this
 * closes the last link: the parsed {@link EventTypeKey} actually resolves a handler bean. This is the seam
 * that lets an event be handled on one tier yet dead on another — e.g. {@code repository.team} (permission
 * events keyed to a tier with no handler) or GitLab group events.
 *
 * <p><b>Ground truth without a Spring context.</b> The set of registered keys is read straight from the
 * production handler classes: every concrete {@link EventHandler} under the kind's package
 * is reflectively constructed without a Spring context. The test reads its tool and event name.
 *
 * <p><b>"Claims to handle".</b> A fixture is only required to resolve when its event token is the suffix
 * of some registered key — i.e. the system genuinely handles that event type on <em>some</em> tier.
 * Fixtures for events we deliberately ignore (e.g. {@code deployment}, {@code star}, {@code watch}) have
 * no handler on any tier and are skipped, so this never produces a false failure. The bug it catches is
 * the <em>partial</em> case: an event handled on one tier but silently dropped on another (exactly
 * {@code team}: {@code organization.team} handled, {@code repository.team} was not).
 *
 * <p><b>All four integrations are covered.</b> GitHub uses the {@link #resolutionFailures}
 * helper (its {@code X-GitHub-Event} is sourced from the fixture filename, and some filenames encode a
 * payload variant rather than a bare event token, so the claimed-token skip is the right fit there).
 * GitLab, Slack, and Outline read their event token straight from the payload
 * ({@code object_kind}/{@code event_name}, the bolt {@code event.type}, the dotted {@code event}
 * respectively), so they run through the stricter {@link #assertFixturesResolveOrAllowlisted} helper:
 * every committed fixture must EITHER resolve a registered handler OR appear on an explicit, justified
 * allowlist, so a fixture for an event handled on <em>no</em> tier fails the build until someone decides.
 */
class WebhookFixtureHandlerResolutionTest extends BaseUnitTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // A provider's handlers live in the owners of what they write, so each name covers its package in every owner.
    private static final String GITHUB_HANDLER_PACKAGE = "de.tum.cit.aet.hephaestus.**.github";
    private static final Path GITHUB_FIXTURE_DIR = Paths.get("src/test/resources/integrations/github");

    private static final GitHubSubjectKeyDeriver GITHUB_DERIVER = new GitHubSubjectKeyDeriver(
            new GitHubProperties(new GitHubProperties.App(42L, null, null, null, null, null)));
    private static final GitHubSubjectParser GITHUB_PARSER = new GitHubSubjectParser();

    private static final String GITLAB_HANDLER_PACKAGE = "de.tum.cit.aet.hephaestus.**.gitlab";
    private static final Path GITLAB_FIXTURE_DIR = Paths.get("src/test/resources/integrations/gitlab");
    private static final GitLabSubjectKeyDeriver GITLAB_DERIVER = new GitLabSubjectKeyDeriver();
    private static final GitLabSubjectParser GITLAB_PARSER = new GitLabSubjectParser();

    private static final String SLACK_HANDLER_PACKAGE = "de.tum.cit.aet.hephaestus.**.slack";
    private static final Path SLACK_FIXTURE_DIR = Paths.get("src/test/resources/integrations/slack");
    private static final SlackSubjectKeyDeriver SLACK_DERIVER = new SlackSubjectKeyDeriver();
    private static final SlackSubjectParser SLACK_PARSER = new SlackSubjectParser();

    private static final String OUTLINE_HANDLER_PACKAGE = "de.tum.cit.aet.hephaestus.**.outline";
    private static final Path OUTLINE_FIXTURE_DIR = Paths.get("src/test/resources/integrations/outline");
    private static final OutlineSubjectKeyDeriver OUTLINE_DERIVER = new OutlineSubjectKeyDeriver(MAPPER);
    private static final OutlineSubjectParser OUTLINE_PARSER = new OutlineSubjectParser();

    /**
     * GitLab events we <em>receive</em> (a fixture is committed) but deliberately do not mirror, so no
     * handler is registered on any tier. Each stays an explicit, justified ACK-drop rather than a silent
     * skip: a new fixture for any other unhandled event fails the build until it is either handled or
     * added here with a reason. Keyed by the wire event token the deriver emits.
     */
    private static final Map<String, String> GITLAB_ACK_DROP_ALLOWLIST = Map.of(
            "emoji",
            "award/revoke emoji-reaction events — Hephaestus does not model reactions.",
            "feature_flag",
            "feature-flag toggles — outside the mirrored SCM domain.",
            "release",
            "GitLab releases are not mirrored yet (GitLabEventType javadoc: add a handler when needed).",
            "tag_push",
            "tag pushes change no reviewed source; new webhooks no longer subscribe, but webhooks registered earlier still deliver them.",
            "wiki_page",
            "wiki pages are not part of the mirrored SCM domain.");

    /** Slack has no committed webhook fixtures today; every registered bolt event has a handler. */
    private static final Map<String, String> SLACK_ACK_DROP_ALLOWLIST = Map.of();

    /** Every Outline fixture is a document or collection event with the same handler key. */
    private static final Map<String, String> OUTLINE_ACK_DROP_ALLOWLIST = Map.of();

    @Test
    void everyClaimedGithubFixtureResolvesAHandler() throws IOException {
        Set<EventTypeKey> registeredKeys = registeredKeys(GITHUB_HANDLER_PACKAGE);

        // Guard-health: if the registry came back empty the reflective scan silently broke and every
        // assertion below would vacuously pass. Anchor on the two team tiers.
        assertThat(registeredKeys)
                .as("GitHub handler registry must be discoverable and non-empty")
                .isNotEmpty()
                .contains(new EventTypeKey(IntegrationKind.GITHUB, "organization.team"))
                .contains(new EventTypeKey(IntegrationKind.GITHUB, "repository.team"));

        // Event tokens the system claims to handle = the last segment of every registered key
        // ("repository.issues" -> "issues", "organization.team" -> "team").
        Set<String> claimedEventTokens = registeredKeys.stream()
                .map(k -> lastSegment(k.eventType()))
                .collect(Collectors.toCollection(TreeSet::new));

        List<String> failures = resolutionFailures(
                GITHUB_FIXTURE_DIR,
                registeredKeys,
                claimedEventTokens,
                WebhookFixtureHandlerResolutionTest::githubEventToken,
                (payload, eventToken) -> GITHUB_PARSER.parse(GITHUB_DERIVER
                        .read(payload, Map.of("X-GitHub-Event", eventToken))
                        .subject()));

        assertThat(failures)
                .as("Every committed GitHub webhook fixture for a claimed event must round-trip to a "
                        + "registered handler. A listed fixture derives a subject whose parsed EventTypeKey has "
                        + "no handler — the consumer would ACK-drop it silently (invisible data loss).")
                .isEmpty();
    }

    /** A value without a handler is a subscription whose deliveries are ACK-dropped. */
    @Test
    void shouldRegisterAHandlerForExactlyTheGithubEventTypes() {
        Set<String> handledEvents = registeredKeys(GITHUB_HANDLER_PACKAGE).stream()
                .map(key -> lastSegment(key.eventType()))
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> eventTypes = Arrays.stream(GitHubEventType.values())
                .map(GitHubEventType::getValue)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(handledEvents)
                .as("GitHubEventType and the registered GitHub handlers must name the same events")
                .isEqualTo(eventTypes);
    }

    @Test
    void everyGitlabFixtureResolvesOrIsAllowlisted() throws IOException {
        Set<EventTypeKey> registeredKeys = registeredKeys(GITLAB_HANDLER_PACKAGE);
        assertThat(registeredKeys)
                .as("GitLab handler registry must be discoverable and non-empty")
                .isNotEmpty()
                .contains(new EventTypeKey(IntegrationKind.GITLAB, "merge_request"))
                // Anchors the group-tier routing (project/subgroup/member).
                .contains(new EventTypeKey(IntegrationKind.GITLAB, "project"))
                .contains(new EventTypeKey(IntegrationKind.GITLAB, "member"));

        assertFixturesResolveOrAllowlisted(
                "GitLab",
                GITLAB_FIXTURE_DIR,
                registeredKeys,
                payload -> GITLAB_PARSER.parse(GITLAB_DERIVER.deriveConnectionSubject(7L, payload)),
                GITLAB_ACK_DROP_ALLOWLIST);
    }

    @Test
    void everySlackFixtureResolvesOrIsAllowlisted() throws IOException {
        Set<EventTypeKey> registeredKeys = registeredKeys(SLACK_HANDLER_PACKAGE);
        assertThat(registeredKeys)
                .as("Slack handler registry must be discoverable and non-empty")
                .isNotEmpty()
                .contains(new EventTypeKey(IntegrationKind.SLACK, "message"))
                .contains(new EventTypeKey(IntegrationKind.SLACK, "message_im"))
                .contains(new EventTypeKey(IntegrationKind.SLACK, "channel_deleted"))
                .contains(new EventTypeKey(IntegrationKind.SLACK, "group_deleted"));

        // Vacuous while no Slack webhook fixture is committed, and active the instant one lands: a fixture for a bolt
        // event with no handler will fail the
        // build unless it is handled or explicitly allowlisted, mirroring the SCM/Outline invariant.
        assertFixturesResolveOrAllowlisted(
                "Slack",
                SLACK_FIXTURE_DIR,
                registeredKeys,
                payload -> SLACK_PARSER.parse(SLACK_DERIVER.subjectFor(payload)),
                SLACK_ACK_DROP_ALLOWLIST);
    }

    @Test
    void everyOutlineFixtureResolvesOrIsAllowlisted() throws IOException {
        Set<EventTypeKey> registeredKeys = registeredKeys(OUTLINE_HANDLER_PACKAGE);
        assertThat(registeredKeys)
                .as("Outline handler registry must be discoverable and non-empty")
                .isNotEmpty()
                .contains(new EventTypeKey(IntegrationKind.OUTLINE, "document"));

        // Outline's parser folds every event onto the single `document` key, so every committed fixture
        // must resolve. This guards that collapse (and that each fixture yields a well-formed 3-part
        // subject the parser accepts) for the whole committed corpus.
        assertFixturesResolveOrAllowlisted(
                "Outline",
                OUTLINE_FIXTURE_DIR,
                registeredKeys,
                payload -> OUTLINE_PARSER.parse(OUTLINE_DERIVER.deriveSubject(payload)),
                OUTLINE_ACK_DROP_ALLOWLIST);
    }

    @Test
    void shouldRegisterOnlyNamesThatTheReceiversProduce() {
        for (var key : registeredKeys(GITHUB_HANDLER_PACKAGE)) {
            String name = lastSegment(key.eventType());
            assertThat(GitHubEventType.fromString(name)).isNotNull();
            String body = switch (name) {
                case "installation", "installation_repositories", "installation_target" ->
                    """
                        {
                          "action":"%s","target_type":"Organization","account":{"id":1,"login":"org"},
                          "installation":{"id":1,"app_id":2,"account":{"id":1,"login":"org"}},
                          "repositories_added":[],"repositories_removed":[]
                        }
                        """.formatted(
                                    switch (name) {
                                        case "installation" -> "created";
                                        case "installation_repositories" -> "added";
                                        default -> "renamed";
                                    });
                case "repository",
                        "organization",
                        "membership",
                        "projects_v2",
                        "projects_v2_item",
                        "projects_v2_status_update" -> """
                        {"organization":{"login":"org"},"installation":{"id":1}}
                        """;
                case "team" -> key.eventType().startsWith("organization.") ? """
                        {"organization":{"login":"org"},"installation":{"id":1}}
                        """ : """
                        {"repository":{"owner":{"login":"org"},"name":"repo"},"installation":{"id":1}}
                        """;
                default -> """
                        {"repository":{"owner":{"login":"org"},"name":"repo"},"installation":{"id":1}}
                        """;
            };
            assertThat(GITHUB_PARSER.parse(GITHUB_DERIVER
                            .read(MAPPER.readTree(body), Map.of("X-GitHub-Event", name))
                            .subject()))
                    .isEqualTo(key);
        }

        var gitLabKeys = Arrays.stream(GitLabEventType.values())
                .map(type -> GITLAB_PARSER.parse(GITLAB_DERIVER.deriveConnectionSubject(
                        7L, MAPPER.createObjectNode().put("object_kind", type.getValue()))))
                .toList();
        assertThat(registeredKeys(GITLAB_HANDLER_PACKAGE)).isSubsetOf(gitLabKeys);

        var slackKeys = List.of(
                        "app_home_opened",
                        "app_uninstalled",
                        "tokens_revoked",
                        "member_joined_channel",
                        "member_left_channel",
                        "channel_left",
                        "group_left",
                        "channel_archive",
                        "group_archive",
                        "channel_deleted",
                        "group_deleted",
                        "channel_rename",
                        "group_rename",
                        "message",
                        "message_im")
                .stream()
                .map(name -> SLACK_PARSER.parse(SLACK_DERIVER.subjectFor(MAPPER.readTree("""
                        {"team_id":"T1","event":{"type":"%s","channel_type":"%s","channel":"C1","user":"U1"}}
                        """.formatted(
                        name.equals("message_im") ? "message" : name, name.equals("message_im") ? "im" : "channel")))))
                .toList();
        assertThat(registeredKeys(SLACK_HANDLER_PACKAGE)).isSubsetOf(slackKeys);

        var outline = MAPPER.readTree("""
                {"webhookSubscriptionId":"subscription","event":"documents.update"}
                """);
        assertThat(registeredKeys(OUTLINE_HANDLER_PACKAGE))
                .containsExactly(OUTLINE_PARSER.parse(OUTLINE_DERIVER.deriveSubject(outline)));
    }

    /** Payload-driven kinds derive their event token from the body, so no header/filename is needed. */
    @FunctionalInterface
    private interface KeyForPayload {
        EventTypeKey apply(JsonNode payload);
    }

    /**
     * Stricter sibling of {@link #resolutionFailures}: for a payload-driven integration, every committed
     * fixture must EITHER resolve a registered handler OR carry an event token on the explicit
     * {@code allowlist}. Three outcomes fail the build, each naming the fixture:
     * <ul>
     *   <li><b>parser rejection</b> — a received payload could not even be turned into a routable key;</li>
     *   <li><b>partial drop</b> — the event is handled on <em>some</em> tier (its token is claimed) but the
     *       derived key resolves no handler (the {@code repository.team} bug class); never allowlist these;</li>
     *   <li><b>unhandled &amp; not allowlisted</b> — no handler anywhere and no conscious allowlist entry.</li>
     * </ul>
     * It also fails on a <b>stale</b> allowlist entry no fixture exercises, so a fixed gap or removed
     * fixture cannot leave a dead justification behind.
     */
    private static void assertFixturesResolveOrAllowlisted(
            String kindLabel,
            Path fixtureDir,
            Set<EventTypeKey> registeredKeys,
            KeyForPayload keyForPayload,
            Map<String, String> allowlist)
            throws IOException {
        Set<String> claimedEventTokens = registeredKeys.stream()
                .map(k -> lastSegment(k.eventType()))
                .collect(Collectors.toCollection(TreeSet::new));

        List<String> failures = new ArrayList<>();
        Set<String> allowlistTokensSeen = new TreeSet<>();

        List<Path> fixtures;
        if (!Files.isDirectory(fixtureDir)) {
            fixtures = List.of();
        } else {
            try (var stream = Files.list(fixtureDir)) {
                fixtures = stream.filter(p -> p.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .toList();
            }
        }

        for (Path fixture : fixtures) {
            String name = fixture.getFileName().toString();
            JsonNode payload = MAPPER.readTree(Files.readAllBytes(fixture));
            EventTypeKey key;
            try {
                key = keyForPayload.apply(payload);
            } catch (RuntimeException e) {
                failures.add(name + " -> deriver/parser rejected the payload: " + e.getMessage());
                continue;
            }
            if (registeredKeys.contains(key)) {
                continue;
            }
            String token = lastSegment(key.eventType());
            if (claimedEventTokens.contains(token)) {
                failures.add(name + " (event="
                        + token
                        + ") -> PARTIAL DROP: this event is handled on another tier but derived key "
                        + key
                        + " resolves no handler. Fix the routing — do NOT allowlist.");
            } else if (allowlist.containsKey(token)) {
                allowlistTokensSeen.add(token);
            } else {
                failures.add(name + " (event="
                        + token
                        + ") -> UNHANDLED on every tier and not allowlisted. Either register a handler or add "
                        + "an explicit allowlist entry justifying the ACK-drop so it can never regress silently.");
            }
        }

        assertThat(failures)
                .as(
                        "Every committed %s webhook fixture must resolve a registered handler or be explicitly "
                                + "allowlisted as an intentional ACK-drop. Offending fixtures below would be dropped "
                                + "silently by ProviderEventConsumer (invisible data loss).",
                        kindLabel)
                .isEmpty();

        Set<String> staleAllowlist = new TreeSet<>(allowlist.keySet());
        staleAllowlist.removeAll(allowlistTokensSeen);
        assertThat(staleAllowlist)
                .as(
                        "Stale %s allowlist entries: no committed fixture derives these tokens anymore (a handler "
                                + "was added or the fixture removed). Remove them so the allowlist stays honest.",
                        kindLabel)
                .isEmpty();
    }

    /** Kind-agnostic: derive the {@link EventTypeKey} the routing pipeline would compute for a fixture. */
    @FunctionalInterface
    private interface KeyForFixture {
        EventTypeKey apply(JsonNode payload, String eventToken);
    }

    private static List<String> resolutionFailures(
            Path fixtureDir,
            Set<EventTypeKey> registeredKeys,
            Set<String> claimedEventTokens,
            Function<Path, String> eventTokenOf,
            KeyForFixture keyForFixture)
            throws IOException {
        List<String> failures = new ArrayList<>();
        if (!Files.isDirectory(fixtureDir)) {
            return failures;
        }
        List<Path> fixtures;
        try (var stream = Files.list(fixtureDir)) {
            fixtures = stream.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
        for (Path fixture : fixtures) {
            String eventToken = eventTokenOf.apply(fixture);
            // Only events the system claims to handle on some tier are required to resolve.
            if (!claimedEventTokens.contains(eventToken)) {
                continue;
            }
            JsonNode payload = MAPPER.readTree(Files.readAllBytes(fixture));
            EventTypeKey key;
            try {
                key = keyForFixture.apply(payload, eventToken);
            } catch (RuntimeException e) {
                failures.add(fixture.getFileName() + " -> parser rejected derived subject: " + e.getMessage());
                continue;
            }
            if (!registeredKeys.contains(key)) {
                failures.add(fixture.getFileName() + " (event=" + eventToken + ") -> no handler for key " + key);
            }
        }
        return failures;
    }

    /** GitHub's {@code X-GitHub-Event} equals the fixture filename's first dot-delimited segment. */
    private static String githubEventToken(Path fixture) {
        String name = fixture.getFileName().toString();
        if (name.endsWith(".json")) {
            name = name.substring(0, name.length() - ".json".length());
        }
        int dot = name.indexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    private static Set<EventTypeKey> registeredKeys(String packageToScan) {
        // Ground truth = the set of handler classes on the classpath, NOT the beans that would be wired
        // in a given profile. GitLab/Slack/Outline handlers are @ConditionalOnProperty/@ConditionalOnServerRole
        // gated, and the default ClassPathScanningCandidateComponentProvider evaluates @Conditional and would
        // silently drop every gated handler (empty registry → the guard passes vacuously). Bypass condition
        // evaluation entirely by matching on assignability alone.
        var typeFilter = new AssignableTypeFilter(EventHandler.class);
        var provider = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader mr) throws IOException {
                return typeFilter.match(mr, getMetadataReaderFactory());
            }
        };
        provider.addIncludeFilter(typeFilter);

        Set<EventTypeKey> keys = new HashSet<>();
        List<String> introspectionFailures = new ArrayList<>();
        for (var candidate : provider.findCandidateComponents(packageToScan)) {
            String className = candidate.getBeanClassName();
            if (className == null) {
                continue;
            }
            try {
                Class<?> clazz = Class.forName(className);
                // A handler that is no component is a bean of a configuration, which is read below.
                if (!clazz.isAnnotationPresent(Component.class)) {
                    continue;
                }
                EventHandler handler = instantiateForKey(clazz);
                keys.add(new EventTypeKey(
                        IntegrationKind.fromName(handler.tool().toUpperCase(Locale.ROOT)), handler.eventName()));
            } catch (Throwable t) {
                introspectionFailures.add(className + " -> " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }

        for (var configuration : configurations(packageToScan)) {
            for (var method : configuration.getDeclaredMethods()) {
                if (method.isAnnotationPresent(Bean.class)
                        && EventHandler.class.isAssignableFrom(method.getReturnType())) {
                    var handler = handlerOf(configuration, method);
                    keys.add(new EventTypeKey(
                            IntegrationKind.fromName(handler.tool().toUpperCase(Locale.ROOT)), handler.eventName()));
                }
            }
        }

        // A handler we cannot introspect is a hole in the guard — fail loudly rather than under-cover.
        assertThat(introspectionFailures)
                .as("Every %s handler must be reflectively introspectable to read its routing key", packageToScan)
                .isEmpty();
        return keys;
    }

    private static List<Class<?>> configurations(String packageToScan) {
        var filter = new AnnotationTypeFilter(Configuration.class);
        var provider = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader mr) throws IOException {
                return filter.match(mr, getMetadataReaderFactory());
            }
        };
        return provider.findCandidateComponents(packageToScan).stream()
                .<Class<?>>map(candidate ->
                        ClassUtils.resolveClassName(Objects.requireNonNull(candidate.getBeanClassName()), null))
                .toList();
    }

    private static EventHandler handlerOf(Class<?> configuration, Method method) {
        try {
            var constructor = configuration.getDeclaredConstructor();
            constructor.setAccessible(true);
            method.setAccessible(true);
            return (EventHandler) method.invoke(constructor.newInstance(), collaborators(method.getParameterTypes()));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("No handler from " + method, failure);
        }
    }

    /**
     * Construct a handler to read its tool and event name. Neither method calls a collaborator.
     */
    private static EventHandler instantiateForKey(Class<?> clazz) throws ReflectiveOperationException {
        Constructor<?> ctor = Arrays.stream(clazz.getDeclaredConstructors())
                .max(Comparator.comparingInt(Constructor::getParameterCount))
                .orElseThrow(() -> new NoSuchMethodException("no constructor on " + clazz.getName()));
        ctor.setAccessible(true);
        return (EventHandler) ctor.newInstance(collaborators(ctor.getParameterTypes()));
    }

    /** A bound method reference to clients::open needs an instance even before the first event arrives. */
    private static Object[] collaborators(Class<?>[] parameters) {
        var arguments = new Object[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            if (parameters[i] == ConnectionClients.class) {
                arguments[i] = mock(ConnectionClients.class, invocation -> {
                    throw new AssertionError("Reading a routing key must not open a connection");
                });
            }
        }
        return arguments;
    }

    private static String lastSegment(String eventType) {
        int dot = eventType.lastIndexOf('.');
        return dot < 0 ? eventType : eventType.substring(dot + 1);
    }
}
