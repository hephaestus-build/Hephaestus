package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSecretTokenTest.releaseCandidateRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionUpkeep;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrarFixture;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.ShippedLogEncoder;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The webhooks of one GitLab connection, from the comparison with GitLab to what the connection stores. */
@Tag("unit")
class GitLabWebhookSetupTest extends BaseUnitTest {
    private static final String API_ORIGIN = "https://app.example.com";
    private static final PublicApiUrls URLS =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(API_ORIGIN + "/api")));
    private static final String OLD_ORIGIN = "https://old.example.com";
    private static final String KEY = "routing-key-for-webhook-service-tests-0123";
    private static final String NEXT_KEY = "next-routing-key-for-webhook-service-tests";
    private static final long CONNECTION_ID = 5L;
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, "42", CONNECTION_ID);
    private static final String CONNECTION_URL = API_ORIGIN + "/webhooks/gitlab/connections/" + CONNECTION_ID + "/";
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final UUID HOOK = UUID.randomUUID();
    private static final GitLabWebhookRoute ROUTE = owner(CONNECTION_ID, 1L, "https://gitlab.com", 42L);

    @Mock
    private GitLabWebhookClient webhookClient;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final InstanceWebhooksFixture installation = new InstanceWebhooksFixture(URLS);
    private final WebhookRegistrarFixture connection = new WebhookRegistrarFixture(
            REF, new GitLabConfig("https://gitlab.com", 42L, null), new GitLabHeldResources(), installation);
    private final GitLabWebhookSecretToken webhookSecretToken = credential(KEY, null);
    private GitLabWebhookSetup setup;

    /** The webhooks of the group at GitLab. */
    private final List<WebhookInfo> hooks = new ArrayList<>();

    private final List<WebhookConfig> registered = new ArrayList<>();
    private long nextHookId = 100L;

    @BeforeEach
    void setUp() {
        setup = setup(webhookSecretToken);
        lenient()
                .when(webhookClient.latestDelivery(anyLong(), anyLong(), any(), anyLong(), anyLong()))
                .thenReturn(Delivery.NO_EVENTS);
    }

    private GitLabWebhookSetup setup(GitLabWebhookSecretToken token) {
        return new GitLabWebhookSetup(webhookClient, new GitLabWebhookAddresses(URLS, token, installation), meters);
    }

    /** What the credential of a created webhook proves at the URL that GitLab posts to. */
    private static GitLabWebhookRoute proven(GitLabWebhookSecretToken token, WebhookConfig config) {
        assertThat(config.url()).startsWith(CONNECTION_URL).doesNotContain("?");
        String[] named = config.url().substring(CONNECTION_URL.length()).split("/", -1);
        assertThat(named).hasSize(2);
        return token.verify(config.token(), CONNECTION_ID, named[0], named[1]).orElseThrow();
    }

    private static GitLabWebhookSecretToken credential(@Nullable String secret, @Nullable String previous) {
        return new GitLabWebhookSecretToken(new WebhookRoutingProperties(secret, previous));
    }

    /** The webhook URL {@code token} issues for {@code route}. */
    private static String connectionUrl(GitLabWebhookSecretToken token, GitLabWebhookRoute route) {
        GitLabWebhookSecretToken.Issued issued = token.issue(route);
        return CONNECTION_URL + issued.keyId() + "/" + issued.routeId();
    }

    /** The URL of the webhook that a 1.0 release candidate registered for the owner of {@code route}. */
    private static String releaseCandidateUrl(String secret, GitLabWebhookRoute route) {
        return releaseCandidateUrl(secret, route, "my-org");
    }

    private static String releaseCandidateUrl(String secret, GitLabWebhookRoute route, String groupPath) {
        return CONNECTION_URL + releaseCandidateRoute(secret, route, groupPath);
    }

    /** What the credential of the stored group webhook names, for another owner. */
    private static GitLabWebhookRoute owner(long connectionId, long workspaceId, String origin, long groupId) {
        return new GitLabWebhookRoute(connectionId, workspaceId, origin, groupId, REGISTRATION, HOOK, null);
    }

    private static String connectionUrl(GitLabWebhookSecretToken token) {
        return connectionUrl(token, ROUTE);
    }

    /** The group's webhooks as GitLab keeps them: listed, fetched, created and deleted through the client. */
    private void fakeGroupHooks() {
        // doAnswer, so it also replaces a stub that throws.
        lenient().doAnswer(inv -> List.copyOf(hooks)).when(webhookClient).listGroupWebhooks(1L, CONNECTION_ID, 42L);
        lenient()
                .when(webhookClient.getGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), anyLong()))
                .thenAnswer(inv -> hooks.stream()
                        .filter(hook -> hook.id() == (long) inv.getArgument(3))
                        .findFirst());
        lenient()
                .when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                .thenAnswer(inv -> {
                    WebhookConfig config = inv.getArgument(3);
                    registered.add(config);
                    WebhookInfo hook = new WebhookInfo(nextHookId++, config.url());
                    hooks.add(hook);
                    return hook;
                });
    }

    private void storeHook(WebhookInfo hook) {
        hooks.add(hook);
        connection.held = groupHook(hook.id(), ProviderResource.fingerprint(hook.url()));
    }

    private void storeHook(long webhookId, String url) {
        storeHook(new WebhookInfo(webhookId, url));
    }

    /** A webhook of a 1.0 release candidate: its credential names no registration, and its ownership is not recorded. */
    private void storeHookWithoutOwnership(long webhookId, String url) {
        hooks.add(new WebhookInfo(webhookId, url));
        connection.held = groupHook(webhookId, null);
    }

    private static WebhookSet groupHook(long webhookId, @Nullable String ownershipHash) {
        return ConnectionWebhookFixtures.group(
                REGISTRATION, new WebhookSet.Hook(HOOK, null, Long.toString(webhookId), ownershipHash));
    }

    private @Nullable Long groupHookId() {
        return connection
                .held
                .single()
                .map(hook -> Long.valueOf(hook.nativeId()))
                .orElse(null);
    }

    private static WebClientResponseException answer(HttpStatus status) {
        return WebClientResponseException.create(
                status.value(), status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }

    @Test
    void shouldNameWebhooksOnlyWithARoutingSecret() {
        assertThat(setup.isConfigured()).isTrue();
        assertThat(setup(credential(null, null)).isConfigured()).isFalse();
    }

    @Test
    void shouldMissTheHooksOnlyOfAnActiveConnectionThatStoresNone() {
        assertThat(connection.isDue(setup)).isTrue();

        connection.held = groupHook(99L, ProviderResource.fingerprint(connectionUrl(webhookSecretToken)));
        assertThat(connection.isDue(setup)).isFalse();

        connection.held = WebhookSet.NONE;
        connection.config = null;
        assertThat(connection.isDue(setup)).isFalse();
    }

    @Test
    void shouldLeaveMissingHooksToTheHealthCheckWhileGitLabRefusesTheToken() {
        connection.problems.add(ConnectionProblemType.CREDENTIAL_REFUSED);
        // Another problem does not hide the refusal.
        connection.problems.add(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(connection.isDue(setup)).isFalse();

        connection.problems.remove(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(connection.isDue(setup)).isTrue();
    }

    @Test
    void shouldLeaveMissingHooksToTheHealthCheckWhileTheCredentialCannotBeRead() {
        connection.rotationFailedAt = Instant.EPOCH;

        assertThat(connection.isDue(setup)).isFalse();
    }

    @Nested
    class RegisterWebhook {

        @BeforeEach
        void setUp() {
            fakeGroupHooks();
        }

        @Test
        void shouldSkipForNonGitLab() {
            connection.config = null;

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.NOT_USABLE);
        }

        @Test
        void shouldRegisterTheConnectionHookWithItsOwnCredential() {
            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(registered).singleElement().satisfies(config -> {
                var route = proven(webhookSecretToken, config);
                assertThat(route.groupId()).isEqualTo(42L);
                assertThat(route.projectId()).isNull();
                assertThat(route.registration()).isEqualTo(connection.held.registration());
                assertThat(route.hook())
                        .isEqualTo(connection.held.single().orElseThrow().id());
            });
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void shouldRegisterItsOwnHookRatherThanAdoptAnUnrecordedOne() {
            hooks.add(new WebhookInfo(77L, connectionUrl(webhookSecretToken)));
            hooks.add(new WebhookInfo(78L, API_ORIGIN + "/webhooks/gitlab"));

            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(registered).hasSize(1);
        }

        @Test
        void shouldRecordTheOwnershipOfAReleaseCandidateHookBeforeItIsReplaced() {
            // The key that registered the webhook is the current one, or the previous one after a rotation.
            for (GitLabWebhookSecretToken accepting : List.of(webhookSecretToken, credential(NEXT_KEY, KEY))) {
                hooks.clear();
                nextHookId = 100L;
                connection.released.clear();
                clearInvocations(connection.registrations);
                String url = releaseCandidateUrl(KEY, ROUTE);
                storeHookWithoutOwnership(99L, url);

                Outcome result = connection.check(setup(accepting));

                assertThat(result).isEqualTo(Outcome.COMPLETE);
                InOrder order = inOrder(connection.registrations, webhookClient);
                order.verify(connection.registrations)
                        .recordOwnership(
                                eq(1L), eq(CONNECTION_ID), any(), eq(HOOK), eq(ProviderResource.fingerprint(url)));
                order.verify(webhookClient)
                        .registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));
                order.verify(connection.registrations).completeRegistrations(eq(1L), eq(CONNECTION_ID), any(), any());
                assertThat(connection.released).singleElement().satisfies(resource -> {
                    assertThat(resource.resourceId()).isEqualTo("99");
                    assertThat(resource.ownershipHash()).isEqualTo(ProviderResource.fingerprint(url));
                });
                assertThat(groupHookId()).isEqualTo(100L);
                assertThat(connection.held.registration()).isNotEqualTo(REGISTRATION);
                assertThat(connection.held.single())
                        .hasValueSatisfying(hook -> assertThat(hook.id()).isNotEqualTo(HOOK));
            }
        }

        @Test
        void shouldRecordTheOwnershipOfAReleaseCandidateHookAtTheOldAddressAfterTheConfirmedMove() {
            String url = releaseCandidateUrl(KEY, ROUTE).replace(API_ORIGIN, OLD_ORIGIN);
            storeHookWithoutOwnership(99L, url);
            installation.confirmMove();

            connection.check(setup);

            assertThat(connection.released).singleElement().satisfies(resource -> {
                assertThat(resource.resourceId()).isEqualTo("99");
                assertThat(resource.ownershipHash()).isEqualTo(ProviderResource.fingerprint(url));
            });
        }

        @Test
        void shouldKeepAReleaseCandidateHookWithItsOwnershipWhenItsReplacementFails() {
            String url = releaseCandidateUrl(KEY, ROUTE);
            storeHookWithoutOwnership(99L, url);
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(HttpStatus.BAD_GATEWAY));

            assertThat(connection.check(setup(credential(NEXT_KEY, KEY)))).isEqualTo(Outcome.NO_ANSWER);

            assertThat(connection.held).isEqualTo(groupHook(99L, ProviderResource.fingerprint(url)));
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).as("left to discovery").isTrue();
        }

        /** The answer to a revoked token comes before any fallback, also for a webhook without recorded ownership. */
        @Test
        void shouldKeepAReleaseCandidateHookWhenGitLabRefusesTheToken() {
            storeHookWithoutOwnership(8944L, releaseCandidateUrl(KEY, ROUTE));
            doThrow(answer(HttpStatus.UNAUTHORIZED)).when(webhookClient).getGroupWebhook(1L, CONNECTION_ID, 42L, 8944L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.NO_ANSWER);
            assertThat(connection.held).isEqualTo(groupHook(8944L, null));
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isFalse();
            verify(webhookClient, never()).listGroupWebhooks(anyLong(), anyLong(), anyLong());
        }

        /** An upgrade: the receiver no longer accepts the webhook, and GitLab refuses the token at the first check. */
        @Test
        void shouldReplaceAReleaseCandidateHookAsSoonAsAWorkingTokenIsStored() {
            storeHookWithoutOwnership(8944L, releaseCandidateUrl(KEY, ROUTE));
            doThrow(answer(HttpStatus.UNAUTHORIZED)).when(webhookClient).getGroupWebhook(1L, CONNECTION_ID, 42L, 8944L);
            connection.readBack(setup);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);

            connection.credentialsGeneration++;
            fakeGroupHooks();
            assertThat(connection.isDueAgain(setup)).isTrue();
            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("8944");
            assertThat(connection.problems).isEmpty();
            assertThat(connection.restored).isEqualTo(1);
        }

        /**
         * An upgrade of a database that stores no address: only the recorded webhook can show it, and GitLab refuses the
         * token that reads the webhook.
         */
        @Test
        void shouldLearnTheAddressAndReplaceTheHookAsSoonAsAWorkingTokenIsStored() {
            SyncConnections connections = mock();
            when(connections.findActive(Set.of(IntegrationKind.GITLAB)))
                    .thenReturn(List.of(
                            new SyncConnections.Active(1L, CONNECTION_ID, IntegrationKind.GITLAB, Instant.EPOCH)));
            var workspaces = WorkspaceSummaryFixtures.active(1L);
            var upkeep = new ConnectionUpkeep(
                    List.of(),
                    List.of(setup),
                    mock(),
                    mock(),
                    connection.registrar(),
                    mock(),
                    connections,
                    workspaces,
                    installation);
            installation.becomeUndecided();
            storeHookWithoutOwnership(8944L, releaseCandidateUrl(KEY, ROUTE));
            doThrow(answer(HttpStatus.UNAUTHORIZED)).when(webhookClient).getGroupWebhook(1L, CONNECTION_ID, 42L, 8944L);
            upkeep.checkAll();
            assertThat(installation.storedAddress()).isNull();
            assertThat(installation.providerChangesAllowed()).isFalse();

            connection.credentialsGeneration++;
            fakeGroupHooks();
            upkeep.onCredentialsReplaced(
                    new ConnectionCredentialsReplacedEvent(CONNECTION_ID, 1L, IntegrationKind.GITLAB, null, null));

            assertThat(installation.storedAddress()).isEqualTo(API_ORIGIN);
            assertThat(installation.providerChangesAllowed()).isTrue();
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("8944");
        }

        @Test
        void shouldLeaveTheStoredHookAloneWhenItsOwnershipIsRecorded() {
            storeHook(99L, connectionUrl(webhookSecretToken));

            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(registered).isEmpty();
            verify(connection.registrations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
        }

        @Test
        void shouldNotRecordTheOwnershipOfAHookThatDoesNotPostToExactlyTheReleaseCandidateRoute() {
            String url = releaseCandidateUrl(KEY, ROUTE);
            String prefix = url.substring(0, url.lastIndexOf('/') + 1);
            List<String> foreign = new ArrayList<>(List.of(
                    url + "?hephaestus_resource=unrecorded",
                    url + "/",
                    url + "x",
                    prefix + "changed-by-an-operator",
                    prefix,
                    // The credential of a webhook with its own identity proves nothing about a webhook without one.
                    connectionUrl(webhookSecretToken),
                    "https://elsewhere.example" + URI.create(url).getRawPath(),
                    API_ORIGIN + "/webhooks/gitlab/connections/" + (CONNECTION_ID + 1) + "/"
                            + releaseCandidateRoute(KEY, ROUTE, "my-org"),
                    releaseCandidateUrl(KEY, ROUTE, "my-old-org")));
            for (var other : List.of(
                    owner(CONNECTION_ID + 1, 1L, "https://gitlab.com", 42L),
                    owner(CONNECTION_ID, 2L, "https://gitlab.com", 42L),
                    owner(CONNECTION_ID, 1L, "https://gitlab.example.com", 42L),
                    owner(CONNECTION_ID, 1L, "https://gitlab.com", 43L))) {
                foreign.add(releaseCandidateUrl(KEY, other));
            }
            for (GitLabWebhookSecretToken accepting : List.of(webhookSecretToken, credential(NEXT_KEY, KEY))) {
                for (String unowned : foreign) {
                    hooks.clear();
                    connection.released.clear();
                    storeHookWithoutOwnership(99L, unowned);

                    connection.check(setup(accepting));

                    verify(connection.registrations, never())
                            .recordOwnership(anyLong(), anyLong(), any(), any(), any());
                    // Without its ownership, a removal waits for an instance admin.
                    assertThat(connection.released)
                            .as(unowned)
                            .allSatisfy(resource ->
                                    assertThat(resource.ownershipHash()).isNull());
                }
            }
        }

        @Test
        void shouldNotRecordTheOwnershipOfAHookThatGitLabDoesNotShow() {
            storeHookWithoutOwnership(99L, releaseCandidateUrl(KEY, ROUTE));
            hooks.clear();

            connection.check(setup);

            verify(connection.registrations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
        }

        @Test
        void shouldNotRecordTheOwnershipOfAHookUnderAKeyThisServerDoesNotAccept() {
            storeHookWithoutOwnership(99L, releaseCandidateUrl(NEXT_KEY, ROUTE));

            Outcome result = connection.check(setup);

            verify(connection.registrations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
            assertThat(result).isEqualTo(Outcome.LEFT_ALONE);
            assertThat(registered).isEmpty();
            assertThat(connection.released).isEmpty();
        }

        @Test
        void shouldRegisterBesideTheSharedLegacyHookWithoutTouchingIt() {
            storeHook(99L, API_ORIGIN + "/webhooks/gitlab");

            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(registered).noneMatch(config -> config.url().equals(API_ORIGIN + "/webhooks/gitlab"));
        }

        @Test
        void shouldReRegisterWhenTheStoredHookWasDeleted() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            hooks.clear();

            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void shouldRetireOwnPreviousKeyHookOnlyAfterTheNewOneIsRecorded() {
            GitLabWebhookSecretToken rotating = credential(NEXT_KEY, KEY);
            storeHook(99L, connectionUrl(webhookSecretToken));

            assertThat(connection.check(setup(rotating))).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("99");
            verify(connection.registrations).beginRegistration(eq(1L), eq(CONNECTION_ID), eq(3L), eq(7L), any(), any());
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"REQUEST_TIMEOUT", "CONFLICT", "INTERNAL_SERVER_ERROR", "BAD_GATEWAY", "GATEWAY_TIMEOUT"})
        void shouldKeepTheStoredHookAndLeaveTheRegistrationToDiscoveryWhenTheOutcomeIsUnknown(HttpStatus status) {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(status));

            Outcome result = connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(result).isEqualTo(Outcome.NO_ANSWER);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isTrue();
        }

        @Test
        void shouldKeepTheStoredHookWhenTheRegistrationTimesOut() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(new IllegalStateException("Timeout on blocking read"));
            var rotated = setup(credential(NEXT_KEY, KEY));

            assertThat(connection.check(rotated)).isEqualTo(Outcome.NO_ANSWER);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isTrue();
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"BAD_REQUEST", "UNAUTHORIZED", "FORBIDDEN", "NOT_FOUND", "UNPROCESSABLE_CONTENT"})
        void shouldKeepTheStoredHookAndCloseTheRegistrationWhenGitLabRefusesIt(HttpStatus status) {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(status));

            connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isFalse();
        }

        @Test
        void shouldKeepTheStoredHookAndCloseTheRegistrationWhenGitLabLimitsIt() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(new ProviderReply.ThrottleException(Instant.EPOCH));

            assertThat(connection.check(setup(credential(NEXT_KEY, KEY)))).isEqualTo(Outcome.NO_ANSWER);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isFalse();
        }

        @Test
        void shouldKeepTheStoredHookAndCloseTheRegistrationWhenNothingWasSent() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(new GitLabWebhookClient.NotSentException(new IllegalStateException("no credential")));
            var rotated = setup(credential(NEXT_KEY, KEY));

            assertThat(connection.check(rotated)).isEqualTo(Outcome.NO_ANSWER);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isFalse();
        }

        @Test
        void shouldSendNothingWhenTheConnectionChangedBeforeTheRegistration() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            doThrow(new ObjectOptimisticLockingFailureException(Connection.class, CONNECTION_ID))
                    .when(connection.registrations)
                    .beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());

            Outcome result = connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(result).isEqualTo(Outcome.SUPERSEDED);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
        }

        @Test
        void shouldKeepItsHookWhenTheConnectedGroupGetsAnotherPath() {
            connection.check(setup);
            connection.accountLogin = "my-renamed-org";
            lenient()
                    .doThrow(answer(HttpStatus.FORBIDDEN))
                    .when(webhookClient)
                    .registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));

            assertThat(connection.isDue(setup)).isFalse();
            assertThat(connection.readBack(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(connection.problems).isEmpty();
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(registered).hasSize(1);
        }

        @Test
        void shouldLeaveAHookOfANewerKeyToTheServerThatHoldsIt() {
            GitLabWebhookSecretToken newer = credential(NEXT_KEY, KEY);
            storeHook(99L, connectionUrl(newer));

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.LEFT_ALONE);
            assertThat(registered).isEmpty();
            assertThat(hooks).extracting(WebhookInfo::id).containsExactly(99L);
            assertThat(groupHookId()).isEqualTo(99L);
        }

        @Test
        void shouldNotRecordItsHookOverOneAConcurrentRegistrationRecordedFirst() {
            storeHook(99L, API_ORIGIN + "/webhooks/gitlab");
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        WebhookConfig config = inv.getArgument(3);
                        // A registration under a newer key recorded its webhook while this one was creating its own.
                        storeHook(555L, connectionUrl(credential(NEXT_KEY, KEY)));
                        WebhookInfo hook = new WebhookInfo(nextHookId++, config.url());
                        hooks.add(hook);
                        return hook;
                    });

            assertThat(connection.check(setup))
                    .as("the second try finds the webhook of the newer key")
                    .isEqualTo(Outcome.LEFT_ALONE);

            assertThat(groupHookId()).isEqualTo(555L);
            // Only the webhook that this registration created is removed.
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
        }

        @Test
        void shouldKeepTheHookAConcurrentRegistrationRecordedWhenItsOwnRecordLoses() {
            storeHook(99L, API_ORIGIN + "/webhooks/gitlab");
            // doAnswer, because the shared stub cannot answer the null arguments of a `when` call.
            doAnswer(inv -> {
                        // The other registration recorded its webhook first; this write conflicts.
                        storeHook(555L, connectionUrl(credential(NEXT_KEY, KEY)));
                        throw new ObjectOptimisticLockingFailureException(Connection.class, 1L);
                    })
                    .when(connection.registrations)
                    .completeRegistrations(eq(1L), eq(CONNECTION_ID), any(), any());

            assertThat(connection.check(setup)).isEqualTo(Outcome.LEFT_ALONE);

            assertThat(groupHookId()).isEqualTo(555L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L, 555L);
        }

        @Test
        void shouldRecordOneReturnedHookWithoutBlindDuplicateDeletion() {
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        WebhookConfig config = inv.getArgument(3);
                        registered.add(config);
                        // GitLab handled the request twice.
                        hooks.add(new WebhookInfo(100L, config.url()));
                        hooks.add(new WebhookInfo(101L, config.url()));
                        return new WebhookInfo(101L, config.url());
                    });

            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(100L, 101L);
        }

        @Test
        void shouldReportRegistrationStatusWithoutLoggingTheProviderBody() {
            when(webhookClient.listGroupWebhooks(1L, CONNECTION_ID, 42L)).thenReturn(List.of());
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(WebClientResponseException.create(
                            500,
                            "Server Error",
                            HttpHeaders.EMPTY,
                            "private-response-body with private-webhook-secret".getBytes(StandardCharsets.UTF_8),
                            StandardCharsets.UTF_8));
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabWebhookSetup.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                Outcome result = connection.check(setup);
                assertThat(result).isEqualTo(Outcome.NO_ANSWER);
                var failures = appender.list.stream()
                        .filter(event -> event.getLevel() == Level.WARN)
                        .toList();
                assertThat(failures).hasSize(1);
                ILoggingEvent event = failures.getFirst();
                assertThat(event.getKeyValuePairs()).isNotNull();
                var fields = event.getKeyValuePairs().stream()
                        .collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
                assertThat(fields)
                        .containsExactlyInAnyOrderEntriesOf(Map.of(
                                "event.name",
                                "integration.webhook.registration.failed",
                                "integration.kind",
                                IntegrationKind.GITLAB,
                                "workspace.id",
                                1L,
                                "http.response.status_code",
                                500));
                assertThat(event.getFormattedMessage()).isEqualTo("GitLab webhook registration failed");
                assertThat(event.getArgumentArray()).isNullOrEmpty();
                assertThat(event.getThrowableProxy()).isNull();
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "UNPROCESSABLE_CONTENT"})
        void shouldShowThatGitLabRefusesTheWebhookWhenItRejectsTheCreation(HttpStatus refusal) {
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(refusal));

            connection.check(setup);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.isDue(setup)).isFalse();
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"UNAUTHORIZED", "TOO_MANY_REQUESTS", "BAD_GATEWAY"})
        void shouldShowAnUnconfirmedWebhookAndAskAgainWhenTheTokenOrTheTimeIsTheCause(HttpStatus answer) {
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(answer));

            connection.check(setup);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.isDue(setup)).isFalse();
            connection.pass(Duration.ofMinutes(5));
            assertThat(connection.isDue(setup)).isTrue();
        }

        @Test
        void shouldNotClaimARefusedWebhookWhileTheEarlierOneStays() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(HttpStatus.UNPROCESSABLE_CONTENT));

            connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldReturnFailedOn403() {
            when(webhookClient.listGroupWebhooks(1L, CONNECTION_ID, 42L)).thenReturn(List.of());
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(WebClientResponseException.create(
                            403, "Forbidden", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));

            connection.accountLogin = "private-account-login-canary";
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabWebhookSetup.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                Outcome result = connection.check(setup);

                assertThat(result).isEqualTo(Outcome.REFUSED);
                assertThat(appender.list)
                        .anySatisfy(
                                event -> assertThat(event.getKeyValuePairs()).anySatisfy(pair -> {
                                    assertThat(pair.key).isEqualTo("http.response.status_code");
                                    assertThat(pair.value).isEqualTo(403);
                                }))
                        .allSatisfy(event -> assertThat(ShippedLogEncoder.encode(event))
                                .doesNotContain("private-account-login-canary"));
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }
    }

    @Nested
    class CheckWebhookHealth {

        @BeforeEach
        void bindActiveHookedWorkspace() {
            fakeGroupHooks();
        }

        @Test
        void shouldReportARegistrationRefusalWithoutTheAccountLogin() {
            connection.accountLogin = "private-account-login-canary";
            connection.held = groupHook(99L, "hash");
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(WebClientResponseException.create(
                            403, "Forbidden", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabWebhookSetup.class);
            var appender = new ListAppender<ILoggingEvent>();
            appender.start();
            logger.addAppender(appender);
            try {
                connection.readBack(setup);

                assertThat(appender.list)
                        .anySatisfy(event ->
                                assertThat(event.getFormattedMessage()).isEqualTo("GitLab webhook registration failed"))
                        .allSatisfy(event -> assertThat(ShippedLogEncoder.encode(event))
                                .doesNotContain("private-account-login-canary"));
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }

        @Test
        void shouldKeepTheFailureOnAnUnreadableCheckAndClearItAfterDelivery() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.GROUP, 42L, 99L))
                    .thenReturn(Delivery.CONNECTION_ERROR)
                    .thenThrow(new IllegalStateException("history unavailable"))
                    .thenReturn(Delivery.SUCCESS);

            connection.readBack(setup);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
            assertThat(meters.get("gitlab.webhook.delivery.failures").counter().count())
                    .isEqualTo(1);
            connection.readBack(setup);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
            connection.readBack(setup);
            assertThat(connection.problems).isEmpty();
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
        }

        /** A server can stop after it stored the webhook and before it reported the end of the refusal. */
        @Test
        void shouldEndARefusalWhenTheConnectionHasAHook() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));
            connection.problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.GROUP, 42L, 99L))
                    .thenReturn(Delivery.SUCCESS);

            connection.readBack(setup);

            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldIgnoreAnObservationWhenTheHookWasReplacedDuringTheRead() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.GROUP, 42L, 99L))
                    .thenAnswer(call -> {
                        connection.held = groupHook(100L, "newer-hash");
                        return Delivery.HTTP_ERROR;
                    });
            connection.readBack(setup);
            assertThat(connection.problems).isEmpty();
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void leavesExecutableWebhookUntouched() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));

            connection.readBack(setup);

            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
            assertThat(groupHookId()).isEqualTo(99L);
        }

        @Test
        void shouldKeepAStoredHookAtAPreviousPathOnTheSameOrigin() {
            String canonical = connectionUrl(webhookSecretToken);
            String previous = API_ORIGIN + "/hooks" + URI.create(canonical).getRawPath();
            storeHook(new WebhookInfo(99L, previous, "executable"));

            connection.readBack(setup);

            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(registered.getFirst().url()).startsWith(CONNECTION_URL);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void reRegistersAutoDisabledWebhook() {
            // GitLab kept the webhook row but flipped it to alert_status=disabled — an existence check
            // alone would pass forever, so this is the invisible-failure the health check must heal.
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "disabled"));

            connection.readBack(setup);

            // A fresh webhook is registered and its id persisted; only that captures the disabled webhook's removal.
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("99");
            verify(webhookClient).registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void shouldReplaceAGroupHookOfAnEarlierVersionThatHasNoIdentity() {
            // An earlier version marked the URL and recorded its hash. The receiver refuses that webhook's token.
            String url = releaseCandidateUrl(KEY, ROUTE) + "?hephaestus_resource=" + UUID.randomUUID();
            storeHook(new WebhookInfo(99L, url, "executable"));

            connection.readBack(setup);

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(proven(webhookSecretToken, registered.getFirst()).registration())
                    .isEqualTo(connection.held.registration());
            assertThat(connection.released).singleElement().satisfies(resource -> {
                assertThat(resource.resourceId()).isEqualTo("99");
                assertThat(resource.ownershipHash()).isEqualTo(ProviderResource.fingerprint(url));
            });
        }

        @Test
        void shouldKeepAGroupHookOfAnEarlierVersionWhenGitLabDoesNotReplaceIt() {
            String url = releaseCandidateUrl(KEY, ROUTE) + "?hephaestus_resource=" + UUID.randomUUID();
            storeHook(new WebhookInfo(99L, url, "executable"));
            WebhookSet before = connection.held;
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(HttpStatus.BAD_GATEWAY));

            connection.readBack(setup);

            assertThat(connection.held).isEqualTo(before);
            assertThat(connection.released).isEmpty();
        }

        @Test
        void shouldReplaceADisabledHookOnlyAfterTheServerMayChangeSomethingAtAProvider() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "disabled"));
            WebhookSet before = connection.held;
            installation.hold();

            connection.readBack(setup);

            assertThat(connection.check(setup)).isEqualTo(Outcome.PUBLIC_ADDRESS_NOT_CONFIRMED);
            assertThat(connection.problems).isEmpty();
            assertThat(registered).isEmpty();
            assertThat(connection.released).isEmpty();
            assertThat(connection.held).isEqualTo(before);

            installation.confirmMove();
            connection.readBack(setup);

            assertThat(registered).hasSize(1);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("99");
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void leavesADisabledSharedLegacyHookInPlace() {
            storeHook(new WebhookInfo(99L, API_ORIGIN + "/webhooks/gitlab", "disabled"));

            connection.readBack(setup);

            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void replacesAnEnabledStoredHookOnTheRemovedSharedEndpoint() {
            // A workspace whose stored id is a webhook on /webhooks/gitlab gets refusals for every delivery while
            // GitLab
            // still reports the webhook as executable. Its own connection webhook is registered; the foreign one stays.
            storeHook(new WebhookInfo(99L, API_ORIGIN + "/webhooks/gitlab", "executable"));

            connection.readBack(setup);

            verify(webhookClient).registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        /** A restored copy of the database holds the webhook and the token of the installation that it was copied from. */
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "https://original.example.com%s",
                    "http://app.example.com%s",
                    "https://app.example.com:8443%s",
                    "not a url %s"
                })
        void shouldLeaveAGroupHookAtAnotherPublicAddressUntilItIsDeletedAtGitLab(String address) {
            String path = URI.create(connectionUrl(webhookSecretToken)).getRawPath();
            storeHook(new WebhookInfo(99L, address.formatted(path), "disabled"));
            WebhookSet before = connection.held;

            connection.readBack(setup);
            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.LEFT_ALONE);
            assertThat(connection.held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(connection.released).isEmpty();
            verify(connection.registrations, never())
                    .beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            // The way out after a real move: an admin deletes the old webhook at GitLab.
            hooks.clear();
            connection.readBack(setup);

            assertThat(registered)
                    .singleElement()
                    .satisfies(config -> assertThat(config.url()).startsWith(CONNECTION_URL));
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(connection.problems).isEmpty();
        }

        private String oldUrl() {
            return connectionUrl(webhookSecretToken).replace(API_ORIGIN, OLD_ORIGIN);
        }

        @Test
        void shouldReplaceTheHookAtTheOldAddressOnlyAfterTheMoveIsConfirmedAndAllowed() {
            installation.belongTo(OLD_ORIGIN);
            storeHook(new WebhookInfo(99L, oldUrl(), "executable"));
            WebhookSet before = connection.held;

            connection.readBack(setup);
            installation.confirmMove();
            installation.hold();
            connection.readBack(setup);

            assertThat(connection.held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(connection.released).isEmpty();
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            installation.confirmMove();
            connection.readBack(setup);

            assertThat(registered)
                    .singleElement()
                    .satisfies(config -> assertThat(config.url()).startsWith(CONNECTION_URL));
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("99");
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldStoreThisAddressAndGoOnWhenTheFirstHookOfAnUndecidedInstallationPostsHere() {
            installation.becomeUndecided();
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "disabled"));

            connection.readBack(setup);

            assertThat(installation.storedAddress()).isEqualTo(API_ORIGIN);
            assertThat(registered).hasSize(1);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void shouldStoreTheOtherAddressAndSendNothingWhenTheFirstHookOfAnUndecidedInstallationPostsThere() {
            installation.becomeUndecided();
            storeHook(new WebhookInfo(99L, oldUrl(), "disabled"));
            WebhookSet before = connection.held;

            connection.readBack(setup);

            assertThat(installation.storedAddress()).isEqualTo(OLD_ORIGIN);
            assertThat(connection.held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(connection.released).isEmpty();
        }

        @Test
        void shouldDecideNothingAndSendNothingWhenGitLabNoLongerHasTheHookOfAnUndecidedInstallation() {
            installation.becomeUndecided();
            storeHook(99L, connectionUrl(webhookSecretToken));
            hooks.clear();
            WebhookSet before = connection.held;

            connection.readBack(setup);

            assertThat(installation.storedAddress()).isNull();
            assertThat(connection.held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(connection.problems).isEmpty();

            installation.confirmMove();
            connection.readBack(setup);

            assertThat(registered).hasSize(1);
        }

        @Test
        void shouldClearTheProblemWhenTheHookPostsToThisAddressAgain() {
            connection.problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));

            connection.readBack(setup);

            assertThat(connection.problems).isEmpty();
            assertThat(registered).isEmpty();
        }

        @Test
        void shouldRegisterAMissingHook() {
            connection.readBack(setup);

            assertThat(registered).hasSize(1);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void reRegistersExternallyDeletedWebhook() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            hooks.clear();

            connection.readBack(setup);

            // Nothing to delete for a row that's already gone; a fresh webhook is registered.
            verify(webhookClient).registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));
            assertThat(groupHookId()).isEqualTo(100L);
        }
    }

    /**
     * GitLab Community Edition has no group webhook API and answers 404; an unlicensed instance, or a token without the
     * Owner role, answers 403. Either way the connection keeps one webhook on each connection.monitored project.
     */
    @Nested
    class ProjectHooks {

        private final Map<Long, List<WebhookInfo>> projectHooks = new HashMap<>();
        private final List<Long> registeredOn = new ArrayList<>();
        private final Set<Long> refusing = new HashSet<>();

        @BeforeEach
        void setUp() {
            refuseGroupHooks(HttpStatus.NOT_FOUND);
            lenient()
                    .when(webhookClient.listProjectWebhooks(eq(1L), eq(CONNECTION_ID), anyLong()))
                    .thenAnswer(inv -> {
                        long project = inv.getArgument(2);
                        if (refusing.contains(project)) throw answer(HttpStatus.FORBIDDEN);
                        return List.copyOf(projectHooks.getOrDefault(project, List.of()));
                    });
            lenient()
                    .when(webhookClient.getProjectWebhook(eq(1L), eq(CONNECTION_ID), anyLong(), anyLong()))
                    .thenAnswer(inv -> projectHooks.getOrDefault((long) inv.getArgument(2), List.of()).stream()
                            .filter(hook -> hook.id() == (long) inv.getArgument(3))
                            .findFirst());
            lenient()
                    .when(webhookClient.registerProjectWebhook(
                            eq(1L), eq(CONNECTION_ID), anyLong(), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        long project = inv.getArgument(2);
                        if (refusing.contains(project)) throw answer(HttpStatus.FORBIDDEN);
                        WebhookConfig config = inv.getArgument(3);
                        registered.add(config);
                        registeredOn.add(project);
                        WebhookInfo hook = new WebhookInfo(nextHookId++, config.url());
                        projectHooks
                                .computeIfAbsent(project, ignored -> new ArrayList<>())
                                .add(hook);
                        return hook;
                    });
        }

        private void refuseGroupHooks(HttpStatus status) {
            lenient().doThrow(answer(status)).when(webhookClient).listGroupWebhooks(1L, CONNECTION_ID, 42L);
        }

        /** Makes the creation on one project fail; the others still succeed. */
        private void failCreationOn(long projectId, RuntimeException failure) {
            doThrow(failure)
                    .when(webhookClient)
                    .registerProjectWebhook(eq(1L), eq(CONNECTION_ID), eq(projectId), any(WebhookConfig.class));
        }

        /** A group webhook that GitLab no longer has, because the instance left the tier that offers it. */
        private void storeLostGroupHook() {
            connection.held = groupHook(99L, "group-hash");
            lenient()
                    .when(webhookClient.getGroupWebhook(1L, CONNECTION_ID, 42L, 99L))
                    .thenReturn(Optional.empty());
        }

        private void monitor(long... projectIds) {
            connection.monitored.clear();
            for (long projectId : projectIds) {
                connection.monitored.add(projectId);
            }
        }

        private Map<Long, Long> storedHooks() {
            return connection.held.projectHooks().stream()
                    .collect(Collectors.toMap(
                            hook -> Objects.requireNonNull(hook.projectId()), hook -> Long.valueOf(hook.nativeId())));
        }

        @Test
        void shouldRegisterAHookOnEachMonitoredProjectWhenGitLabHasNoGroupHooks() {
            monitor(7L, 8L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(registeredOn).containsExactly(7L, 8L);
            assertThat(registered).hasSize(2);
            for (int i = 0; i < 2; i++) {
                var route = proven(webhookSecretToken, registered.get(i));
                var hook = connection.held.projectHooks().get(i);
                assertThat(route.registration()).isEqualTo(connection.held.registration());
                assertThat(route.hook()).isEqualTo(hook.id());
                assertThat(route.projectId()).isEqualTo(hook.projectId());
            }
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            assertThat(groupHookId()).isNull();
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldUseProjectHooksWhenGitLabForbidsGroupHooks() {
            refuseGroupHooks(HttpStatus.FORBIDDEN);
            monitor(7L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(storedHooks()).containsOnlyKeys(7L);
        }

        @Test
        void shouldKeepTheGroupHookPathWhenGitLabListsGroupHooks() {
            fakeGroupHooks();
            monitor(7L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(storedHooks()).isEmpty();
            verify(webhookClient, never()).registerProjectWebhook(anyLong(), anyLong(), anyLong(), any());
        }

        @Test
        void shouldRegisterOnlyANewlyMonitoredProjectAndNotAskForGroupHooksAgain() {
            monitor(7L);
            connection.check(setup);
            UUID registration = connection.held.registration();
            monitor(7L, 9L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(registeredOn).containsExactly(7L, 9L);
            assertThat(connection.held.registration()).isEqualTo(registration);
            assertThat(proven(webhookSecretToken, registered.getLast()).registration())
                    .isEqualTo(registration);
            assertThat(storedHooks()).containsOnlyKeys(7L, 9L);
            verify(webhookClient, times(1)).listGroupWebhooks(1L, CONNECTION_ID, 42L);
        }

        @Test
        void shouldReplaceTheProjectHooksOnlyWhenANewTokenGotTheGroupHook() {
            monitor(7L, 8L);
            connection.check(setup);
            Map<Long, Long> projects = storedHooks();
            fakeGroupHooks();
            when(webhookClient.registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        assertThat(storedHooks())
                                .as("they serve until the group webhook exists")
                                .isEqualTo(projects);
                        assertThat(connection.released).isEmpty();
                        WebhookInfo hook = new WebhookInfo(
                                nextHookId++, inv.<WebhookConfig>getArgument(3).url());
                        hooks.add(hook);
                        return hook;
                    });
            connection.credentialsGeneration++;
            assertThat(connection.isDueAgain(setup)).isTrue();

            Outcome result = connection.checkAfterNewCredential(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(groupHookId()).isEqualTo(102L);
            assertThat(connection.released)
                    .allMatch(resource -> resource.type() == ResourceType.PROJECT_HOOK)
                    .extracting(ProviderResource::resourceId)
                    .containsExactlyInAnyOrder("100", "101");
            assertThat(connection.problems).isEmpty();
            assertThat(connection.restored).as("no webhook was missing").isZero();
            assertThat(connection.isDue(setup)).isFalse();
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"FORBIDDEN", "NOT_FOUND", "BAD_GATEWAY"})
        void shouldChangeNothingWhenANewTokenMayNotListTheGroupHooks(HttpStatus status) {
            monitor(7L, 8L);
            connection.check(setup);
            WebhookSet before = connection.held;
            refuseGroupHooks(status);
            connection.credentialsGeneration++;

            Outcome result = connection.checkAfterNewCredential(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            verify(webhookClient, times(2)).listGroupWebhooks(1L, CONNECTION_ID, 42L);
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
            assertThat(connection.held).isEqualTo(before);
            assertThat(connection.released).isEmpty();
            assertThat(connection.problems).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"FORBIDDEN", "BAD_GATEWAY"})
        void shouldKeepTheProjectHooksWithoutAProblemWhenANewTokenGetsNoGroupHook(HttpStatus status) {
            monitor(7L, 8L);
            connection.check(setup);
            WebhookSet before = connection.held;
            fakeGroupHooks();
            doThrow(answer(status))
                    .when(webhookClient)
                    .registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));
            connection.credentialsGeneration++;

            Outcome result = connection.checkAfterNewCredential(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            verify(webhookClient).registerGroupWebhook(eq(1L), eq(CONNECTION_ID), eq(42L), any(WebhookConfig.class));
            assertThat(connection.held).isEqualTo(before);
            assertThat(connection.released).isEmpty();
            assertThat(connection.problems).isEmpty();
            assertThat(connection.isDue(setup)).isFalse();
            assertThat(connection.hasOpenRegistration())
                    .as("a look at GitLab can still find a webhook whose answer was lost")
                    .isEqualTo(status == HttpStatus.BAD_GATEWAY);
        }

        @Test
        void shouldAskForNoGroupHookWhileAProjectHookPostsToAnotherPublicAddress() {
            String url = "https://original.example.com/webhooks/gitlab";
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(37L, url, "executable"))));
            connection.held = ConnectionWebhookFixtures.projects(
                    REGISTRATION,
                    List.of(new WebhookSet.Hook(UUID.randomUUID(), 7L, "37", ProviderResource.fingerprint(url))));
            WebhookSet before = connection.held;
            monitor(7L);
            fakeGroupHooks();

            assertThat(connection.checkAfterNewCredential(setup)).isEqualTo(Outcome.LEFT_ALONE);

            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), anyLong(), any());
            assertThat(connection.held).isEqualTo(before);
            assertThat(connection.released).isEmpty();
        }

        /** Webhooks that exist and match cost no provider call. */
        @Test
        void shouldCallNoProviderWhenEveryMonitoredProjectAlreadyHasItsHook() {
            monitor(7L, 8L);
            connection.check(setup);
            clearInvocations(webhookClient);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            verifyNoInteractions(webhookClient);
        }

        @Test
        void shouldReleaseTheHookOfAProjectThatIsNoLongerMonitored() {
            monitor(7L, 8L);
            connection.check(setup);
            monitor(8L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(connection.released).singleElement().satisfies(resource -> {
                assertThat(resource.type()).isEqualTo(ResourceType.PROJECT_HOOK);
                assertThat(resource.parentId()).isEqualTo("42/7");
                assertThat(resource.resourceId()).isEqualTo("100");
                assertThat(resource.ownershipHash())
                        .isEqualTo(ProviderResource.fingerprint(
                                registered.getFirst().url()));
            });
            assertThat(storedHooks()).containsOnlyKeys(8L);
            assertThat(registeredOn).containsExactly(7L, 8L);
        }

        @Test
        void shouldRecordThatGitLabDeliversNothingWhenItRefusesEveryHook() {
            monitor(7L, 8L);
            refusing.addAll(List.of(7L, 8L));

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.REFUSED);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.withoutWebhook).isEmpty();
            assertThat(connection.hasOpenRegistration()).isFalse();
            assertThat(storedHooks()).isEmpty();
        }

        @Test
        void shouldHookTheProjectsGitLabAcceptsWhenItRefusesOthers() {
            monitor(7L, 8L);
            refusing.add(8L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(storedHooks()).containsOnlyKeys(7L);
        }

        @Test
        void shouldReportTheProjectsWithoutAWebhookUntilGitLabRefusesNone() {
            monitor(1L, 2L, 3L, 4L, 5L);
            refusing.addAll(List.of(2L, 4L));

            connection.check(setup);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.withoutWebhook).containsExactlyInAnyOrder(2L, 4L);

            refusing.remove(2L);
            connection.readBack(setup);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.withoutWebhook).containsExactly(4L);

            refusing.clear();
            connection.readBack(setup);

            assertThat(storedHooks()).containsOnlyKeys(1L, 2L, 3L, 4L, 5L);
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldEndTheProblemSoonAfterTheRefusingProjectIsNoLongerMonitored() {
            monitor(7L, 8L);
            refusing.add(8L);
            connection.check(setup);
            assertThat(connection.isDue(setup)).isFalse();

            monitor(7L);
            assertThat(connection.isDue(setup)).isTrue();
            connection.check(setup);

            assertThat(connection.problems).isEmpty();
            assertThat(connection.isDue(setup)).isFalse();
        }

        /** Each hook stays, so GitLab has no new one to refuse. */
        @Test
        void shouldKeepEachProjectHookWhenTheConnectedGroupGetsAnotherPath() {
            monitor(7L, 8L);
            connection.check(setup);
            connection.accountLogin = "my-renamed-org";
            refusing.addAll(List.of(7L, 8L));

            assertThat(connection.readBack(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(connection.problems).isEmpty();
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            assertThat(registered).hasSize(2);
        }

        @Test
        void shouldReplaceEveryProjectHookUnderANewRoutingKey() {
            monitor(7L, 8L);
            connection.check(setup);
            GitLabWebhookSecretToken rotated = credential(NEXT_KEY, KEY);

            Outcome result = connection.check(setup(rotated));

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(connection.released)
                    .extracting(ProviderResource::parentId, ProviderResource::resourceId)
                    .containsExactlyInAnyOrder(tuple("42/7", "100"), tuple("42/8", "101"));
            assertThat(proven(rotated, registered.getLast()).projectId()).isEqualTo(8L);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 103L));
        }

        @Test
        void shouldReplaceEachProjectHookInItsOwnStepWithinTheRegistration() {
            monitor(7L, 8L);
            connection.check(setup);
            UUID registration = connection.held.registration();
            clearInvocations(connection.registrations);

            connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(connection.held.registration()).isEqualTo(registration);
            verify(connection.registrations, times(2))
                    .completeRegistration(eq(1L), eq(CONNECTION_ID), any(), any(), any());
            verify(connection.registrations, never()).completeRegistrations(anyLong(), anyLong(), any(), any());
            verify(connection.registrations, never())
                    .releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        @Test
        void shouldKeepTheHookOfAProjectThatGitLabRefusesAndReplaceTheOthers() {
            monitor(7L, 8L);
            connection.check(setup);
            refusing.add(8L);

            Outcome result = connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
            assertThat(registeredOn).containsExactly(7L, 8L, 7L);
            // The project keeps a webhook that delivers.
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldReplaceTheSetWithoutANewProjectThatGitLabRefuses() {
            monitor(7L);
            connection.check(setup);
            monitor(7L, 8L);
            refusing.add(8L);

            Outcome result = connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 101L));
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
        }

        @Test
        void shouldKeepTheHookOfAProjectWhenItsReplacementHasAnUnknownOutcome() {
            monitor(7L, 8L);
            connection.check(setup);
            failCreationOn(8L, new IllegalStateException("Timeout on blocking read"));
            var rotated = setup(credential(NEXT_KEY, KEY));

            assertThat(connection.check(rotated)).isEqualTo(Outcome.NO_ANSWER);

            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
            // The new webhook of project 8 can exist, so its registration stays open for discovery.
            assertThat(connection.hasOpenRegistration()).isTrue();
        }

        @Test
        void shouldKeepTheHookOfAProjectAndCloseTheRegistrationWhenGitLabRefusesItsCreation() {
            monitor(7L, 8L);
            connection.check(setup);
            failCreationOn(8L, answer(HttpStatus.FORBIDDEN));

            Outcome result = connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
            assertThat(connection.hasOpenRegistration()).isFalse();
        }

        @Test
        void shouldCreateTheHookAgainAtOnceWhenTheConnectionChangesDuringItsCreation() {
            monitor(7L, 8L);
            connection.check(setup);
            when(webhookClient.registerProjectWebhook(eq(1L), eq(CONNECTION_ID), eq(8L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        connection.config = ((GitLabConfig) Objects.requireNonNull(connection.config))
                                .withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null));
                        var hook = new WebhookInfo(
                                nextHookId++,
                                inv.getArgument(3, WebhookConfig.class).url());
                        projectHooks
                                .computeIfAbsent(8L, ignored -> new ArrayList<>())
                                .add(hook);
                        return hook;
                    });

            Outcome result = connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 104L));
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .as("the replaced ones, and the one that no record names")
                    .containsExactlyInAnyOrder("100", "101", "103");
        }

        @Test
        void shouldReleaseAnUnmonitoredProjectEvenWhenTheReplacementOfTheOthersFails() {
            monitor(7L, 8L, 9L);
            connection.check(setup);
            monitor(7L, 8L);
            refusing.add(8L);

            connection.check(setup(credential(NEXT_KEY, KEY)));

            assertThat(connection.released)
                    .extracting(ProviderResource::parentId)
                    .containsExactly("42/9", "42/7");
            assertThat(storedHooks()).containsOnlyKeys(7L, 8L);
        }

        @Test
        void shouldRetireAGroupHookOnlyWithTheAdoptionOfTheProjectHooks() {
            storeLostGroupHook();
            monitor(7L, 8L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(groupHookId()).isNull();
            assertThat(storedHooks()).containsOnlyKeys(7L, 8L);
            assertThat(connection.released)
                    .extracting(ProviderResource::type, ProviderResource::resourceId)
                    .containsExactly(tuple(ResourceType.GROUP_HOOK, "99"));
            verify(connection.registrations, never())
                    .releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        @Test
        void shouldKeepAGroupHookAndCreateNothingWhenGitLabRefusesOneOfTheProjectsItServes() {
            storeLostGroupHook();
            WebhookSet stored = connection.held;
            monitor(7L, 8L);
            refusing.add(8L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(connection.held).isEqualTo(stored);
            assertThat(registeredOn).isEmpty();
            assertThat(connection.released).isEmpty();
            // The group webhook can still serve both projects, or neither.
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.withoutWebhook).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(longs = {7, 8})
        void shouldKeepAGroupHookAndRemoveOnlyTheNewHooksWhenGitLabRefusesOneCreation(long refused) {
            storeLostGroupHook();
            WebhookSet stored = connection.held;
            monitor(7L, 8L);
            failCreationOn(refused, answer(HttpStatus.FORBIDDEN));

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.withoutWebhook).isEmpty();
            assertThat(connection.held).isEqualTo(stored);
            assertThat(connection.released)
                    .extracting(ProviderResource::type, ProviderResource::resourceId)
                    .containsExactly(tuple(ResourceType.PROJECT_HOOK, "100"));
            assertThat(connection.hasOpenRegistration()).isFalse();
        }

        @Test
        void shouldNotReportDeliveriesAsRestoredWhileAGroupHookIsHidden() {
            connection.problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            storeLostGroupHook();
            monitor(7L, 8L);
            refusing.add(8L);

            connection.check(setup);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        }

        @Test
        void shouldRegisterNothingMoreWhenAnotherReconcileChangedTheHooks() {
            monitor(7L);
            connection.check(setup);
            UUID registration = Objects.requireNonNull(connection.held.registration());
            monitor(7L, 9L);
            var stored =
                    Optional.of(Objects.requireNonNull(projectHooks.get(7L)).getFirst());
            // During the second try too.
            when(webhookClient.getProjectWebhook(1L, CONNECTION_ID, 7L, 100L)).thenAnswer(inv -> {
                connection.held = connection.held.withProjectHook(
                        registration, new WebhookSet.Hook(UUID.randomUUID(), 8L, "77", "hash"));
                return stored;
            });

            Outcome result = connection.readBack(setup);

            assertThat(result).isEqualTo(Outcome.SUPERSEDED);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 77L));
            assertThat(registeredOn).containsExactly(7L);
            assertThat(connection.released).isEmpty();
        }

        @Test
        void shouldKeepANewerHookOfAProjectThatAStaleReconcileReleases() {
            monitor(7L, 8L);
            connection.check(setup);
            UUID registration = Objects.requireNonNull(connection.held.registration());
            monitor(8L);
            var stored =
                    Optional.of(Objects.requireNonNull(projectHooks.get(8L)).getFirst());
            // During the second try too.
            when(webhookClient.getProjectWebhook(1L, CONNECTION_ID, 8L, 101L)).thenAnswer(inv -> {
                connection.held = connection.held.withProjectHook(
                        registration, new WebhookSet.Hook(UUID.randomUUID(), 7L, "77", "hash"));
                return stored;
            });

            Outcome result = connection.readBack(setup);

            assertThat(result).isEqualTo(Outcome.SUPERSEDED);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 77L, 8L, 101L));
            assertThat(connection.released).isEmpty();
        }

        @Test
        void shouldKeepAGroupHookWhenNoProjectHookCanReplaceIt() {
            storeLostGroupHook();
            monitor(7L);
            refusing.add(7L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.REFUSED);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.isDue(setup)).isFalse();
        }

        @Test
        void shouldKeepAGroupHookWhenAProjectHookHasAnUnknownOutcome() {
            storeLostGroupHook();
            monitor(7L);
            failCreationOn(7L, answer(HttpStatus.BAD_GATEWAY));

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.NO_ANSWER);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isTrue();
        }

        /** An example is an address that the GitLab instance does not allow as a webhook target. */
        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"BAD_REQUEST", "UNPROCESSABLE_CONTENT"})
        void shouldGoOnWithTheOtherProjectsWhenGitLabRejectsTheHookOfOne(HttpStatus refusal) {
            monitor(7L, 8L);
            failCreationOn(7L, answer(refusal));

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.PARTLY_REFUSED);
            assertThat(storedHooks()).containsOnlyKeys(8L);
            assertThat(connection.isDue(setup)).isFalse();
        }

        @Test
        void shouldNotTakeARefusedTokenForARefusalOfTheProjects() {
            monitor(7L, 8L);
            failCreationOn(7L, answer(HttpStatus.UNAUTHORIZED));

            assertThat(connection.check(setup)).isEqualTo(Outcome.NO_ANSWER);

            assertThat(connection.withoutWebhook).as("the whole connection").isEmpty();
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(registeredOn)
                    .as("the same token cannot create the second one")
                    .doesNotContain(8L);
        }

        /** GitLab also answers 404 for a webhook that it hides from the token, so the webhook can still exist. */
        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"FORBIDDEN", "NOT_FOUND"})
        void shouldKeepAGroupHookThatGitLabHidesWhenNoProjectIsMonitored(HttpStatus refusal) {
            storeLostGroupHook();
            refuseGroupHooks(refusal);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.REFUSED);
            assertThat(connection.held).isEqualTo(groupHook(99L, "group-hash"));
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration()).isFalse();
            verify(connection.registrations, never())
                    .releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        @Test
        void shouldLeaveProjectHooksToTheServerThatKnowsTheirNewerKey() {
            monitor(7L);
            connection.check(setup(credential(NEXT_KEY, KEY)));

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.LEFT_ALONE);
            assertThat(connection.released).isEmpty();
            assertThat(registeredOn).containsExactly(7L);
        }

        @Test
        void shouldKeepAFailingProjectVisibleWhenAnotherProjectDelivers() {
            monitor(7L, 8L);
            connection.check(setup);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.PROJECT, 7L, 100L))
                    .thenReturn(Delivery.HTTP_ERROR, Delivery.UNKNOWN, Delivery.SUCCESS);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.PROJECT, 8L, 101L))
                    .thenReturn(Delivery.SUCCESS);
            connection.readBack(setup);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_HTTP_ERROR);
            connection.readBack(setup);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_HTTP_ERROR);
            connection.readBack(setup);
            assertThat(connection.problems).isEmpty();
            assertThat(registeredOn).containsExactly(7L, 8L);
        }

        @Test
        void shouldReRegisterADeletedProjectHookOnTheHealthCheck() {
            monitor(7L, 8L);
            connection.check(setup);
            String url = registered.getFirst().url();
            projectHooks.remove(7L);

            connection.readBack(setup);

            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
            assertThat(registeredOn).containsExactly(7L, 8L, 7L);
            assertThat(registered.getLast().url()).isNotEqualTo(url);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
        }

        @Test
        void shouldKeepReportingRefusedHooksOnTheNextReconcileWhenGitLabLostTheStoredOnes() {
            monitor(7L);
            connection.check(setup);
            projectHooks.remove(7L);
            refusing.add(7L);
            connection.readBack(setup);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L));
            assertThat(connection.released).isEmpty();

            Outcome next = connection.check(setup);

            assertThat(next).isEqualTo(Outcome.REFUSED);
        }

        @Test
        void shouldReplaceOnlyTheProjectHookThatGitLabDisabled() {
            monitor(7L, 8L);
            connection.check(setup);
            String url = registered.getFirst().url();
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(100L, url, "disabled"))));

            connection.readBack(setup);

            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("100");
            assertThat(registeredOn).containsExactly(7L, 8L, 7L);
            assertThat(registered.getLast().url()).isNotEqualTo(url);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
        }

        /** One webhook on each of the projects 7 and 8 as an earlier version stored them: one URL, without an identity. */
        private String storeProjectHooksOfAnEarlierVersion() {
            String url = releaseCandidateUrl(KEY, ROUTE) + "?hephaestus_resource=" + UUID.randomUUID();
            String hash = ProviderResource.fingerprint(url);
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(41L, url, "executable"))));
            projectHooks.put(8L, new ArrayList<>(List.of(new WebhookInfo(42L, url, "executable"))));
            connection.held = ConnectionWebhookFixtures.projects(
                    REGISTRATION,
                    List.of(
                            new WebhookSet.Hook(UUID.randomUUID(), 7L, "41", hash),
                            new WebhookSet.Hook(UUID.randomUUID(), 8L, "42", hash)));
            monitor(7L, 8L);
            return hash;
        }

        @Test
        void shouldReplaceTheProjectHooksOfAnEarlierVersionOnTheHealthCheck() {
            String hash = storeProjectHooksOfAnEarlierVersion();

            connection.readBack(setup);

            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            assertThat(registered)
                    .extracting(config -> proven(webhookSecretToken, config).projectId())
                    .containsExactly(7L, 8L);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("41", "42");
            assertThat(connection.released)
                    .extracting(ProviderResource::ownershipHash)
                    .containsOnly(hash);
        }

        @Test
        void shouldKeepAProjectHookOfAnEarlierVersionWhenGitLabDoesNotReplaceIt() {
            storeProjectHooksOfAnEarlierVersion();
            refusing.add(7L);
            failCreationOn(8L, answer(HttpStatus.BAD_GATEWAY));
            WebhookSet before = connection.held;

            connection.readBack(setup);

            assertThat(connection.held).isEqualTo(before);
            assertThat(connection.released).isEmpty();
            assertThat(connection.hasOpenRegistration())
                    .as("the unknown outcome on project 8")
                    .isTrue();
        }

        /** Their stored fingerprints match what GitLab has, but the receiver refuses what they deliver. */
        @Test
        void shouldReportTheProblemWhenGitLabRefusesToReplaceTheHooksOfAnEarlierVersion() {
            storeProjectHooksOfAnEarlierVersion();
            refusing.addAll(List.of(7L, 8L));

            connection.readBack(setup);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(registered).isEmpty();
        }

        /** One webhook at another public address, on project 8 or 7, stops the whole set. */
        @ParameterizedTest
        @ValueSource(longs = {7, 8})
        void shouldLeaveEveryProjectHookWhileOnePostsToAnotherPublicAddress(long foreign) {
            var stored = new ArrayList<WebhookSet.Hook>();
            for (long project : List.of(7L, 8L)) {
                String url = (project == foreign ? "https://original.example.com" : API_ORIGIN) + "/webhooks/gitlab";
                projectHooks.put(project, new ArrayList<>(List.of(new WebhookInfo(project + 30, url, "executable"))));
                stored.add(new WebhookSet.Hook(
                        UUID.randomUUID(), project, Long.toString(project + 30), ProviderResource.fingerprint(url)));
            }
            connection.held = ConnectionWebhookFixtures.projects(REGISTRATION, stored);
            WebhookSet before = connection.held;
            // Project 9 has no webhook yet, and one of the stored webhooks belongs to a project that is not
            // connection.monitored.
            monitor(7L, 9L);

            connection.readBack(setup);
            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.LEFT_ALONE);
            assertThat(connection.held).isEqualTo(before);
            assertThat(registeredOn).isEmpty();
            assertThat(connection.released).isEmpty();
            verify(connection.registrations, never())
                    .beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            // The way out after a real move: an admin deletes the old webhook at GitLab.
            projectHooks.remove(foreign);
            connection.readBack(setup);

            assertThat(registeredOn).containsExactly(7L, 9L);
            assertThat(storedHooks()).containsOnlyKeys(7L, 9L);
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldReadAndReplaceEveryProjectHookAfterTheConfirmedMove() {
            var stored = new ArrayList<WebhookSet.Hook>();
            for (long project : List.of(7L, 8L)) {
                String url = OLD_ORIGIN + "/webhooks/gitlab/connections/" + CONNECTION_ID + "/key/" + project;
                projectHooks.put(project, new ArrayList<>(List.of(new WebhookInfo(project + 30, url, "executable"))));
                stored.add(new WebhookSet.Hook(
                        UUID.randomUUID(), project, Long.toString(project + 30), ProviderResource.fingerprint(url)));
            }
            connection.held = ConnectionWebhookFixtures.projects(REGISTRATION, stored);
            monitor(7L, 8L);
            installation.confirmMove();

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.COMPLETE);
            assertThat(registeredOn).containsExactly(7L, 8L);
            assertThat(connection.released)
                    .extracting(ProviderResource::resourceId)
                    .containsExactly("37", "38");
        }

        /** The stored URL is this server's own, so only GitLab shows that somebody changed the webhook. */
        @Test
        void shouldReadTheProjectHooksOnEachReconcileWhileOnePostsToAnotherPublicAddress() {
            monitor(7L);
            connection.check(setup);
            projectHooks.put(
                    7L,
                    new ArrayList<>(List.of(new WebhookInfo(100L, "https://original.example.com/webhooks/gitlab"))));
            connection.problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
            monitor(7L, 9L);

            Outcome result = connection.check(setup);

            assertThat(result).isEqualTo(Outcome.LEFT_ALONE);
            assertThat(registeredOn).containsExactly(7L);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        }

        @Test
        void shouldShowTheRefusalOrTheOtherAddressAndNeverTheOneThatEnded() {
            String foreign = "https://original.example.com/webhooks/gitlab";
            connection.held = ConnectionWebhookFixtures.projects(
                    REGISTRATION,
                    List.of(new WebhookSet.Hook(UUID.randomUUID(), 7L, "37", ProviderResource.fingerprint(foreign))));
            monitor(7L);
            refusing.add(7L);
            connection.problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            assertThat(connection.check(setup)).isEqualTo(Outcome.REFUSED);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);

            refusing.clear();
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(37L, foreign))));

            assertThat(connection.check(setup)).isEqualTo(Outcome.LEFT_ALONE);

            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        }

        @Test
        void shouldMissTheHooksWhileTheyDifferFromTheMonitoredProjects() {
            monitor(7L);
            connection.check(setup);
            assertThat(connection.isDue(setup)).isFalse();

            monitor(7L, 8L);
            assertThat(connection.isDue(setup)).isTrue();
            connection.check(setup);
            assertThat(connection.isDue(setup)).isFalse();

            monitor(8L);
            assertThat(connection.isDue(setup)).isTrue();
            connection.check(setup);
            assertThat(connection.isDue(setup)).isFalse();
        }

        @Test
        void shouldNotMissTheHookOfAProjectThatRefusedItUntilTheCredentialChanges() {
            monitor(7L, 8L);
            refusing.add(8L);
            connection.check(setup);
            assertThat(connection.isDue(setup)).isFalse();

            // The refusal of one project does not hide another project without a webhook.
            monitor(7L, 8L, 9L);
            assertThat(connection.isDue(setup)).isTrue();

            monitor(7L, 8L);
            connection.credentialsGeneration++;
            assertThat(connection.isDue(setup)).isTrue();
        }

        @Test
        void shouldMissTheHooksAfterANewTokenWhenGitLabRefusedAllOfThem() {
            monitor(7L);
            refusing.add(7L);
            connection.check(setup);
            assertThat(connection.problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(connection.isDue(setup)).isFalse();

            connection.credentialsGeneration++;

            assertThat(connection.isDue(setup)).isTrue();
        }

        @Test
        void shouldMissTheHookOfANewProjectWhenGitLabRefusedAllEarlierOnes() {
            monitor(7L);
            refusing.add(7L);
            connection.check(setup);

            monitor(7L, 8L);
            assertThat(connection.isDue(setup)).isTrue();
            connection.check(setup);

            assertThat(storedHooks()).containsOnlyKeys(8L);
            assertThat(connection.withoutWebhook).containsExactly(7L);
            assertThat(connection.isDue(setup)).isFalse();
        }

        @Test
        void shouldShowNoProblemForAGroupWithoutAMonitoredProjectAndAskAgainWhenItHasOne() {
            connection.check(setup);
            assertThat(connection.problems).isEmpty();
            assertThat(connection.isDue(setup)).isFalse();

            monitor(7L);
            assertThat(connection.isDue(setup)).isTrue();
        }

        @Test
        void shouldHookARefusingProjectOnTheHealthCheckAfterItsAnswerChanged() {
            monitor(7L, 8L);
            refusing.add(8L);
            connection.check(setup);
            refusing.clear();

            connection.readBack(setup);

            assertThat(storedHooks()).containsOnlyKeys(7L, 8L);
        }

        @Test
        void shouldAskGitLabAgainOnTheHealthCheckAfterItRefusedEveryHook() {
            connection.problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            monitor(7L);

            connection.readBack(setup);

            assertThat(storedHooks()).containsOnlyKeys(7L);
            assertThat(connection.problems).isEmpty();
        }

        @Test
        void shouldReportEachDeliveryProblemBesideAnotherProblem() {
            connection.problems.add(ConnectionProblemType.CREDENTIAL_EXPIRING);
            monitor(7L, 8L);
            connection.check(setup);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.PROJECT, 7L, 100L))
                    .thenReturn(Delivery.HTTP_ERROR);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.PROJECT, 8L, 101L))
                    .thenReturn(Delivery.CONNECTION_ERROR);

            connection.readBack(setup);

            assertThat(connection.problems)
                    .containsExactlyInAnyOrder(
                            ConnectionProblemType.CREDENTIAL_EXPIRING,
                            ConnectionProblemType.WEBHOOK_HTTP_ERROR,
                            ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
        }

        @Test
        void shouldKeepADeliveryProblemWhenItsHookDoesNotAnswerWhileAnotherFails() {
            monitor(7L, 8L);
            connection.check(setup);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.PROJECT, 7L, 100L))
                    .thenReturn(Delivery.CONNECTION_ERROR, Delivery.UNKNOWN);
            when(webhookClient.latestDelivery(1L, CONNECTION_ID, HookParent.PROJECT, 8L, 101L))
                    .thenReturn(Delivery.SUCCESS, Delivery.HTTP_ERROR);

            connection.readBack(setup);
            connection.readBack(setup);

            assertThat(connection.problems)
                    .containsExactlyInAnyOrder(
                            ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);
        }

        @Test
        void shouldKeepAStoredGroupHookThatStillExistsWhenTheListingIsRefused() {
            refuseGroupHooks(HttpStatus.FORBIDDEN);
            String url = connectionUrl(webhookSecretToken);
            lenient()
                    .when(webhookClient.getGroupWebhook(1L, CONNECTION_ID, 42L, 99L))
                    .thenReturn(Optional.of(new WebhookInfo(99L, url)));
            connection.held = groupHook(99L, ProviderResource.fingerprint(url));
            monitor(7L);

            assertThat(connection.check(setup)).isEqualTo(Outcome.COMPLETE);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(connection.released).isEmpty();
            verify(webhookClient, never()).registerProjectWebhook(anyLong(), anyLong(), anyLong(), any());
        }
    }
}
