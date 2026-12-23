package de.tum.cit.aet.hephaestus.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Discovery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthException;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackResourceAdapter;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Tag("unit")
class ProviderResourceAdaptersTest {
    private static final PublicApiUrls URLS =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test")));
    private final InstanceWebhooksFixture installation = new InstanceWebhooksFixture(URLS);
    private static final BearerToken TOKEN = new BearerToken("test-provider-token", null);
    /** The connection whose credential is {@link #TOKEN}. Without an owner there is no credential. */
    private static final List<WorkspaceConnectionRef> OWNERS =
            List.of(new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 5L));

    private final ConnectionResources resources = mock(ConnectionResources.class);
    private static final String HOOK_HASH = ProviderResource.fingerprint("https://receiver.example.test/hook");
    private static final ProviderResource GROUP_HOOK = new ProviderResource(
            IntegrationKind.GITLAB, "https://gitlab.example.test", ResourceType.GROUP_HOOK, "99", "42", HOOK_HASH);
    private static final ProviderResource GROUP_REGISTRATION = new ProviderResource(
            IntegrationKind.GITLAB, "https://gitlab.example.test", ResourceType.REGISTRATION, "99", "m", HOOK_HASH);
    private static final ProviderResource SUBSCRIPTION = new ProviderResource(
            IntegrationKind.OUTLINE, "https://outline.example.test", ResourceType.SUBSCRIPTION, "", "42", HOOK_HASH);
    private static final ProviderResource SUBSCRIPTION_REGISTRATION = new ProviderResource(
            IntegrationKind.OUTLINE, "https://outline.example.test", ResourceType.REGISTRATION, "", "m", HOOK_HASH);
    private static final ProviderResource BOT_TOKEN = new ProviderResource(
            IntegrationKind.SLACK,
            "https://slack.com",
            ResourceType.BOT_TOKEN,
            "T1/U1",
            SlackHeldResources.tokenFingerprint(TOKEN.token()),
            null);
    private static final ProviderResource INSTALLATION = new ProviderResource(
            IntegrationKind.GITHUB, "https://github.com", ResourceType.INSTALLATION, "77", "42", null);

    @BeforeEach
    void storeTheCredential() {
        when(resources.removalCredential(any(), eq(OWNERS))).thenReturn(Optional.of(TOKEN));
    }

    @Test
    void githubTreatsAcceptanceAsUncertainAndKeepsTheCapturedAppIdentity() {
        GitHubAppTokenService app = mock(GitHubAppTokenService.class);
        when(app.appId()).thenReturn(77L);
        when(app.isAppConfigured()).thenReturn(true);
        var adapter = new GitHubResourceAdapter(app);
        var config = new GitHubAppConfig(42L, 77L, "https://github.com");
        ProviderResource target = new GitHubHeldResources().of(config, null).getFirst();
        assertThat(adapter.remove(target, List.of(), () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);
        verify(app).installation(42L);
        verify(app).deleteInstallation(42L);
        when(app.appId()).thenReturn(88L);
        assertThat(adapter.remove(target, List.of(), () -> true)).isEqualTo(Removal.NEEDS_AUTHORIZATION);
        assertThat(target.parentId()).isEqualTo("77");
        assertThat(new GitHubHeldResources().of(new GitHubPatConfig(null), TOKEN))
                .isEmpty();
    }

    @Test
    void githubNeverDeletesAfterAnUnreadableInstallationOrARevokedDispatchPermit() {
        GitHubAppTokenService app = mock(GitHubAppTokenService.class);
        when(app.appId()).thenReturn(77L);
        when(app.isAppConfigured()).thenReturn(true);
        ProviderResource target = new ProviderResource(
                IntegrationKind.GITHUB, "https://github.com", ResourceType.INSTALLATION, "77", "42", null);
        var adapter = new GitHubResourceAdapter(app);
        assertThat(adapter.remove(target, List.of(), () -> false)).isEqualTo(Removal.CANCELLED);
        doThrow(wrapped(answer(403))).when(app).installation(42L);
        assertThat(adapter.remove(target, List.of(), () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);
        verify(app, never()).deleteInstallation(anyLong());
    }

    @Test
    void shouldVerifyAbsenceThroughTheAuthenticatedAppScope() {
        GitHubAppTokenService app = mock(GitHubAppTokenService.class);
        when(app.isAppConfigured()).thenReturn(true);
        when(app.appId()).thenReturn(77L);
        when(app.installation(42L)).thenThrow(new InstallationNotFoundException(42L));
        var target = new ProviderResource(
                IntegrationKind.GITHUB, "https://github.com", ResourceType.INSTALLATION, "77", "42", null);
        assertThat(new GitHubResourceAdapter(app).remove(target, List.of(), () -> true))
                .isEqualTo(Removal.VERIFIED_ABSENT);
        verify(app, never()).deleteInstallation(anyLong());
    }

    @Test
    void gitlabReadsTheCapturedHookAndDoesNotDeleteAForeignReusedId() {
        GitLabWebhookClient client = mock(GitLabWebhookClient.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        var adapter =
                new GitLabResourceAdapter(beans.getBeanProvider(GitLabWebhookClient.class), resources, installation);
        String oldUrl = "https://receiver.example.test/api/hooks/old";
        ProviderResource target = new ProviderResource(
                IntegrationKind.GITLAB,
                "https://gitlab.example.test",
                ResourceType.GROUP_HOOK,
                "99",
                "42",
                ProviderResource.fingerprint(oldUrl));
        when(client.listGroupWebhooksWithCredentials(target.origin(), TOKEN.token(), 99L))
                .thenReturn(List.of(new WebhookInfo(42L, "https://foreign.example.test/hook")));
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.DIFFERENT_OWNER);
        verify(client, never())
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
        when(client.listGroupWebhooksWithCredentials(target.origin(), TOKEN.token(), 99L))
                .thenReturn(List.of(new WebhookInfo(42L, oldUrl)));
        when(client.deregisterGroupWebhookWithCredentials(
                        eq(target.origin()), eq(TOKEN.token()), eq(99L), eq(42L), any()))
                .thenReturn(true);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.TERMINAL_SUCCESS);
    }

    @Test
    void gitlabListsEachProjectHookAndRemovesItFromItsProject() {
        GitLabWebhookClient client = mock(GitLabWebhookClient.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        var adapter =
                new GitLabResourceAdapter(beans.getBeanProvider(GitLabWebhookClient.class), resources, installation);
        String url = "https://receiver.example.test/webhooks/gitlab/connections/5/k/r";
        String hash = ProviderResource.fingerprint(url);
        var config = new GitLabConfig("https://gitlab.example.test", 99L, null);
        WebhookSet set = ConnectionWebhookFixtures.projectHooks(hash, new long[] {7L, 8L}, new long[] {40L, 41L});

        List<ProviderResource> resources = set.hooks().stream()
                .map(hook -> new GitLabHeldResources().hook(config, set, hook))
                .toList();

        assertThat(resources)
                .extracting(
                        ProviderResource::type,
                        ProviderResource::parentId,
                        ProviderResource::resourceId,
                        ProviderResource::ownershipHash)
                .containsExactly(
                        tuple(ResourceType.PROJECT_HOOK, "99/7", "40", hash),
                        tuple(ResourceType.PROJECT_HOOK, "99/8", "41", hash));
        ProviderResource target = resources.getFirst();
        when(client.listProjectWebhooksWithCredentials(target.origin(), TOKEN.token(), 7L))
                .thenReturn(List.of(new WebhookInfo(40L, url)));
        when(client.deregisterProjectWebhookWithCredentials(
                        eq(target.origin()), eq(TOKEN.token()), eq(7L), eq(40L), any()))
                .thenReturn(true);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.TERMINAL_SUCCESS);
        verify(client, never()).listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong());
        verify(client, never())
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());

        ProviderResource registration = new ProviderResource(
                IntegrationKind.GITLAB, target.origin(), ResourceType.REGISTRATION, "99/7", "m", hash);
        assertThat(adapter.discoverRegistration(registration, OWNERS)).isEqualTo(new Discovery.Found(List.of(target)));
    }

    @Test
    void gitlabTreatsTheHookOfADeletedProjectAsAbsentOnlyWhileTheGroupIsReadable() {
        GitLabWebhookClient client = mock(GitLabWebhookClient.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        var adapter =
                new GitLabResourceAdapter(beans.getBeanProvider(GitLabWebhookClient.class), resources, installation);
        ProviderResource target = new ProviderResource(
                IntegrationKind.GITLAB,
                "https://gitlab.example.test",
                ResourceType.PROJECT_HOOK,
                "99/7",
                "40",
                ProviderResource.fingerprint("https://receiver.example.test/hook"));
        var notFound = WebClientResponseException.create(404, "Not Found", HttpHeaders.EMPTY, new byte[0], null);
        when(client.listProjectWebhooksWithCredentials(target.origin(), TOKEN.token(), 7L))
                .thenThrow(notFound);
        when(client.projectReadableWithCredentials(target.origin(), TOKEN.token(), 7L))
                .thenReturn(false);

        when(client.groupReadableWithCredentials(target.origin(), TOKEN.token(), 99L))
                .thenReturn(false);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);

        when(client.groupReadableWithCredentials(target.origin(), TOKEN.token(), 99L))
                .thenReturn(true);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.VERIFIED_ABSENT);
        verify(client, never())
                .deregisterProjectWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
    }

    @Test
    void shouldAskAnAdminWhenTheRecordedGitLabHookPostsToAnotherPublicAddress() {
        GitLabWebhookClient client = mock(GitLabWebhookClient.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        var adapter =
                new GitLabResourceAdapter(beans.getBeanProvider(GitLabWebhookClient.class), resources, installation);
        String url = "https://original.example.test/webhooks/gitlab/connections/5/k/r";
        String origin = "https://gitlab.example.test";
        String hash = ProviderResource.fingerprint(url);
        when(client.listGroupWebhooksWithCredentials(origin, TOKEN.token(), 99L))
                .thenReturn(List.of(new WebhookInfo(42L, url)));
        when(client.listProjectWebhooksWithCredentials(origin, TOKEN.token(), 7L))
                .thenReturn(List.of(new WebhookInfo(40L, url)));

        assertThat(adapter.remove(
                        new ProviderResource(IntegrationKind.GITLAB, origin, ResourceType.GROUP_HOOK, "99", "42", hash),
                        OWNERS,
                        () -> true))
                .isEqualTo(Removal.ADMIN_CONFIRMATION);
        assertThat(adapter.remove(
                        new ProviderResource(
                                IntegrationKind.GITLAB, origin, ResourceType.PROJECT_HOOK, "99/7", "40", hash),
                        OWNERS,
                        () -> true))
                .isEqualTo(Removal.ADMIN_CONFIRMATION);
        verify(client, never())
                .deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());
        verify(client, never())
                .deregisterProjectWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any());

        List<Long> removed = new ArrayList<>();
        when(client.deregisterGroupWebhookWithCredentials(eq(origin), eq(TOKEN.token()), eq(99L), eq(42L), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    return removed.add(call.getArgument(3));
                });
        installation.confirmMove();
        installation.hold();
        assertThat(adapter.remove(
                        new ProviderResource(IntegrationKind.GITLAB, origin, ResourceType.GROUP_HOOK, "99", "42", hash),
                        OWNERS,
                        installation::providerChangesAllowed))
                .as("the permit answers a hold, so the claim can be taken back")
                .isEqualTo(Removal.CANCELLED);
        assertThat(removed).isEmpty();

        installation.confirmMove();
        assertThat(adapter.remove(
                        new ProviderResource(IntegrationKind.GITLAB, origin, ResourceType.GROUP_HOOK, "99", "42", hash),
                        OWNERS,
                        () -> true))
                .isEqualTo(Removal.TERMINAL_SUCCESS);
        assertThat(removed).containsExactly(42L);
    }

    @Test
    void gitlabLateDeletionTouchesOnlyItsCapturedHook() {
        GitLabWebhookClient client = mock(GitLabWebhookClient.class);
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        var adapter =
                new GitLabResourceAdapter(beans.getBeanProvider(GitLabWebhookClient.class), resources, installation);
        Map<Long, String> upstream = new ConcurrentHashMap<>(
                Map.of(42L, "https://receiver.example.test/old", 43L, "https://receiver.example.test/fresh"));
        List<Long> accepted = new ArrayList<>();
        when(client.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> upstream.entrySet().stream()
                        .map(entry -> new WebhookInfo(entry.getKey(), entry.getValue()))
                        .toList());
        when(client.deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> {
                    accepted.add(call.getArgument(3));
                    throw unanswered();
                });
        ProviderResource target = new ProviderResource(
                IntegrationKind.GITLAB,
                "https://gitlab.example.test",
                ResourceType.GROUP_HOOK,
                "99",
                "42",
                ProviderResource.fingerprint("https://receiver.example.test/old"));
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);
        accepted.forEach(upstream::remove);
        assertThat(upstream).containsOnlyKeys(43L);
    }

    @Test
    void outlineChecksTheSubscriptionUrlAndRequiresATerminalReply() {
        OutlineWebhookClient client = mock(OutlineWebhookClient.class);
        var adapter = new OutlineResourceAdapter(
                new StaticListableBeanFactory(Map.of("outline", client)).getBeanProvider(OutlineWebhookClient.class),
                resources,
                URLS,
                installation);
        String oldUrl = "https://receiver.example.test/old";
        ProviderResource target = new ProviderResource(
                IntegrationKind.OUTLINE,
                "https://outline.example.test",
                ResourceType.SUBSCRIPTION,
                "",
                "old",
                ProviderResource.fingerprint(oldUrl));
        when(client.listWebhookSubscriptions(target.origin(), TOKEN.token()))
                .thenReturn(
                        List.of(new OutlineWebhookSubscription().id("old").url("https://receiver.example.test/new")));
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.DIFFERENT_OWNER);
        verify(client, never()).deleteWebhookSubscription(anyString(), anyString(), anyString());
        when(client.listWebhookSubscriptions(target.origin(), TOKEN.token()))
                .thenReturn(List.of(new OutlineWebhookSubscription().id("old").url(oldUrl)));
        when(client.deleteWebhookSubscription(target.origin(), TOKEN.token(), "old"))
                .thenReturn(false, true);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.TERMINAL_SUCCESS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskAnAdminWhenTheOutlineSubscriptionPostsToAnotherPublicAddress(boolean recorded) {
        OutlineWebhookClient client = mock(OutlineWebhookClient.class);
        var adapter = new OutlineResourceAdapter(
                new StaticListableBeanFactory(Map.of("outline", client)).getBeanProvider(OutlineWebhookClient.class),
                resources,
                URLS,
                installation);
        String url = "https://original.example.test/webhooks/outline/key/route";
        WebhookSet stored = ConnectionWebhookFixtures.subscription("old", "key/route");
        WebhookSet set = recorded
                ? stored.withOwnership(stored.hooks().getFirst().id(), ProviderResource.fingerprint(url))
                : stored;
        ProviderResource target = new OutlineHeldResources(URLS)
                .hook(
                        new OutlineConfig("https://outline.example.test", null),
                        set,
                        set.hooks().getFirst());
        when(client.listWebhookSubscriptions(target.origin(), TOKEN.token()))
                .thenReturn(List.of(new OutlineWebhookSubscription().id("old").url(url)));

        assertThat(ProviderResource.fingerprint(url).equals(target.ownershipHash()))
                .isEqualTo(recorded);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.ADMIN_CONFIRMATION);
        verify(client, never()).deleteWebhookSubscription(anyString(), anyString(), anyString());

        installation.confirmMove();
        when(client.listWebhookSubscriptions(target.origin(), TOKEN.token()))
                .thenReturn(List.of(new OutlineWebhookSubscription().id("old").url(url + "-of-another-owner")));
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.DIFFERENT_OWNER);
        verify(client, never()).deleteWebhookSubscription(anyString(), anyString(), anyString());

        // Without a recorded hash, the route proves the owner, although its address is the old one.
        when(client.listWebhookSubscriptions(target.origin(), TOKEN.token()))
                .thenReturn(List.of(new OutlineWebhookSubscription().id("old").url(url)));
        installation.hold();
        assertThat(adapter.remove(target, OWNERS, installation::providerChangesAllowed))
                .as("the permit answers a hold, so the claim can be taken back")
                .isEqualTo(Removal.CANCELLED);
        verify(client, never()).deleteWebhookSubscription(anyString(), anyString(), anyString());

        installation.confirmMove();
        when(client.deleteWebhookSubscription(target.origin(), TOKEN.token(), "old"))
                .thenReturn(true);
        assertThat(adapter.remove(target, OWNERS, () -> true)).isEqualTo(Removal.TERMINAL_SUCCESS);
    }

    @Test
    void outlineKeepsItsIdentityCapturableWhenTheProviderClientIsDisabled() {
        var adapter = new OutlineResourceAdapter(
                new StaticListableBeanFactory().getBeanProvider(OutlineWebhookClient.class),
                resources,
                URLS,
                installation);
        WebhookSet set = ConnectionWebhookFixtures.subscription("old", "key/route");
        ProviderResource resource = new OutlineHeldResources(URLS)
                .hook(
                        new OutlineConfig("https://outline.example.test", null),
                        set,
                        set.hooks().getFirst());

        assertThat(resource.resourceId()).isEqualTo("old");
        assertThat(resource.ownershipHash())
                .isEqualTo(ProviderResource.fingerprint("https://receiver.example.test/webhooks/outline/key/route"));
        assertThat(adapter.remove(resource, OWNERS, () -> true)).isEqualTo(Removal.NEEDS_AUTHORIZATION);
    }

    @Test
    void outlineDiscoveryMatchesBothTheAttemptMarkerAndItsImmutableUrl() {
        OutlineWebhookClient client = mock(OutlineWebhookClient.class);
        var adapter = new OutlineResourceAdapter(
                new StaticListableBeanFactory(Map.of("outline", client)).getBeanProvider(OutlineWebhookClient.class),
                resources,
                URLS,
                installation);
        String url = "https://receiver.example.test/old";
        ProviderResource registration = new ProviderResource(
                IntegrationKind.OUTLINE,
                "https://outline.example.test",
                ResourceType.REGISTRATION,
                "",
                "marker-1",
                ProviderResource.fingerprint(url));
        when(client.listWebhookSubscriptions(registration.origin(), TOKEN.token()))
                .thenReturn(List.of(
                        new OutlineWebhookSubscription()
                                .id("owned")
                                .name("Hephaestus documentation sync [marker-1]")
                                .url(url),
                        new OutlineWebhookSubscription()
                                .id("fresh")
                                .name("Hephaestus documentation sync [marker-2]")
                                .url("https://receiver.example.test/fresh"),
                        new OutlineWebhookSubscription()
                                .id("foreign")
                                .name("Hephaestus documentation sync [marker-1]")
                                .url("https://foreign.example.test/hook")));
        assertThat(adapter.discoverRegistration(registration, OWNERS))
                .isInstanceOfSatisfying(
                        Discovery.Found.class,
                        found -> assertThat(found.resources())
                                .extracting(ProviderResource::resourceId)
                                .containsExactly("owned"));
    }

    @Test
    void slackPersistsBothTheTokenAndBotUserWithoutRetainingTheToken() {
        SlackOAuthClient client = mock(SlackOAuthClient.class);
        var adapter = new SlackResourceAdapter(
                new StaticListableBeanFactory(Map.of("slack", client)).getBeanProvider(SlackOAuthClient.class),
                resources);
        String fingerprint = SlackHeldResources.tokenFingerprint(TOKEN.token());
        var config = new SlackConfig("T1", "U1", fingerprint, "Team", null);
        List<ProviderResource> identities = new SlackHeldResources().of(config, TOKEN);
        assertThat(identities)
                .extracting(ProviderResource::type)
                .containsExactly(ResourceType.BOT_USER, ResourceType.BOT_TOKEN);
        assertThat(new SlackHeldResources().of(config, null)).isEqualTo(identities);
        assertThat(identities.toString()).doesNotContain(TOKEN.token());
        when(client.botIdentity(TOKEN.token())).thenReturn(new SlackOAuthClient.BotIdentity(true, "T1", "U1", null));
        assertThat(adapter.remove(identities.get(1), OWNERS, () -> true)).isEqualTo(Removal.TERMINAL_SUCCESS);
        assertThat(adapter.remove(identities.getFirst(), OWNERS, () -> true)).isEqualTo(Removal.ADMIN_CONFIRMATION);
    }

    @Test
    void shouldKeepSlackOperationIdentitiesWhenTheSlackClientIsDisabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(SlackResourceAdapter.class)
                .withBean(ConnectionResources.class, () -> resources)
                .withPropertyValues("hephaestus.integration.slack.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SlackResourceAdapter.class);
                    assertThat(context).doesNotHaveBean(SlackOAuthClient.class);
                    var adapter = context.getBean(SlackResourceAdapter.class);
                    var config = new SlackConfig(
                            "T1", "U1", SlackHeldResources.tokenFingerprint(TOKEN.token()), "Team", null);
                    var identities = new SlackHeldResources().of(config, null);
                    assertThat(identities).hasSize(2);
                    assertThat(adapter.remove(identities.get(1), OWNERS, () -> true))
                            .isEqualTo(Removal.NEEDS_AUTHORIZATION);
                    assertThat(adapter.remove(identities.getFirst(), List.of(), () -> true))
                            .isEqualTo(Removal.ADMIN_CONFIRMATION);
                });
    }

    @Test
    void slackCannotRevokeAReplacementTokenUsingTheOldRemovalIdentity() {
        SlackOAuthClient client = mock(SlackOAuthClient.class);
        var adapter = new SlackResourceAdapter(
                new StaticListableBeanFactory(Map.of("slack", client)).getBeanProvider(SlackOAuthClient.class),
                resources);
        ProviderResource old = new ProviderResource(
                IntegrationKind.SLACK,
                "https://slack.com",
                ResourceType.BOT_TOKEN,
                "T1/U1",
                SlackHeldResources.tokenFingerprint("old-token"),
                null);
        when(resources.removalCredential(old, OWNERS))
                .thenReturn(Optional.of(new BearerToken("replacement-token", null)));
        assertThat(adapter.remove(old, OWNERS, () -> true)).isEqualTo(Removal.NEEDS_AUTHORIZATION);
        verify(client, never()).revokeStrict(anyString(), anyString());
    }

    static Stream<RuntimeException> gitlabFailures() {
        return Stream.of(
                answer(404),
                answer(500),
                unanswered(),
                new DecodingException("not JSON"),
                new IllegalStateException("Timeout on blocking read", new TimeoutException()));
    }

    @ParameterizedTest
    @MethodSource("gitlabFailures")
    void gitlabReportsAProviderThatGivesNoUsableAnswerAsUnconfirmed(RuntimeException failure) {
        GitLabWebhookClient client = mock(GitLabWebhookClient.class);
        when(client.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenThrow(failure);
        var adapter = gitlab(client);

        assertThat(adapter.remove(GROUP_HOOK, OWNERS, () -> fail("sent"))).isEqualTo(Removal.AWAITING_CONFIRMATION);
        assertThat(adapter.discoverRegistration(GROUP_REGISTRATION, OWNERS)).isEqualTo(new Discovery.Unconfirmed());
    }

    static Stream<RuntimeException> outlineFailures() {
        return Stream.of(
                new OutlineApiException("Outline failed", answer(500)),
                new OutlineApiException("Outline is unreachable", unanswered()),
                new OutlineApiException("Outline returned no subscription listing"),
                new ThrottleException(Instant.parse("2026-12-22T12:00:00Z")));
    }

    @ParameterizedTest
    @MethodSource("outlineFailures")
    void outlineReportsAProviderThatGivesNoUsableAnswerAsUnconfirmed(RuntimeException failure) {
        OutlineWebhookClient client = mock(OutlineWebhookClient.class);
        when(client.listWebhookSubscriptions(anyString(), anyString())).thenThrow(failure);
        var adapter = outline(client);

        assertThat(adapter.remove(SUBSCRIPTION, OWNERS, () -> fail("sent"))).isEqualTo(Removal.AWAITING_CONFIRMATION);
        assertThat(adapter.discoverRegistration(SUBSCRIPTION_REGISTRATION, OWNERS))
                .isEqualTo(new Discovery.Unconfirmed());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aCredentialThatTheProviderRefusesNeedsAuthorization(int status) {
        GitLabWebhookClient gitlab = mock(GitLabWebhookClient.class);
        when(gitlab.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenThrow(answer(status));
        OutlineWebhookClient outline = mock(OutlineWebhookClient.class);
        when(outline.listWebhookSubscriptions(anyString(), anyString()))
                .thenThrow(new OutlineApiException("Outline refused the key", answer(status)));

        assertThat(gitlab(gitlab).remove(GROUP_HOOK, OWNERS, () -> fail("sent")))
                .isEqualTo(Removal.NEEDS_AUTHORIZATION);
        assertThat(gitlab(gitlab).discoverRegistration(GROUP_REGISTRATION, OWNERS))
                .isEqualTo(new Discovery.NotAuthorized());
        assertThat(outline(outline).remove(SUBSCRIPTION, OWNERS, () -> fail("sent")))
                .isEqualTo(Removal.NEEDS_AUTHORIZATION);
        assertThat(outline(outline).discoverRegistration(SUBSCRIPTION_REGISTRATION, OWNERS))
                .isEqualTo(new Discovery.NotAuthorized());
    }

    @Test
    void discoveryTellsAnEmptyListingFromOneThatItCouldNotRead() {
        var gitlab = mock(GitLabWebhookClient.class);
        var outline = mock(OutlineWebhookClient.class);
        var nothing = new Discovery.Found(List.of());
        var notAuthorized = new Discovery.NotAuthorized();

        assertThat(gitlab(gitlab).discoverRegistration(GROUP_REGISTRATION, OWNERS))
                .isEqualTo(nothing);
        assertThat(gitlab(gitlab).discoverRegistration(GROUP_REGISTRATION, List.of()))
                .isEqualTo(notAuthorized);
        assertThat(gitlab(null).discoverRegistration(GROUP_REGISTRATION, OWNERS))
                .isEqualTo(notAuthorized);
        assertThat(outline(outline).discoverRegistration(SUBSCRIPTION_REGISTRATION, OWNERS))
                .isEqualTo(nothing);
        assertThat(outline(outline).discoverRegistration(SUBSCRIPTION_REGISTRATION, List.of()))
                .isEqualTo(notAuthorized);
        assertThat(outline(null).discoverRegistration(SUBSCRIPTION_REGISTRATION, OWNERS))
                .isEqualTo(notAuthorized);
    }

    @Test
    void slackReportsAFailedRequestAsUnconfirmedBeforeAndAfterItsRevocation() {
        SlackOAuthClient client = mock(SlackOAuthClient.class);
        var adapter = new SlackResourceAdapter(
                new StaticListableBeanFactory(Map.of("slack", client)).getBeanProvider(SlackOAuthClient.class),
                resources);
        when(client.botIdentity(TOKEN.token()))
                .thenThrow(new SlackOAuthException("internal_error"))
                .thenThrow(new SlackOAuthException("transport_failure"))
                .thenThrow(new SlackOAuthException("invalid_auth"))
                .thenReturn(new SlackOAuthClient.BotIdentity(true, "T1", "U1", null));
        doThrow(new SlackOAuthException("internal_error")).when(client).revokeStrict("T1", TOKEN.token());

        assertThat(adapter.remove(BOT_TOKEN, OWNERS, () -> fail("sent"))).isEqualTo(Removal.AWAITING_CONFIRMATION);
        assertThat(adapter.remove(BOT_TOKEN, OWNERS, () -> fail("sent"))).isEqualTo(Removal.AWAITING_CONFIRMATION);
        assertThat(adapter.remove(BOT_TOKEN, OWNERS, () -> fail("sent"))).isEqualTo(Removal.NEEDS_AUTHORIZATION);
        assertThat(adapter.remove(BOT_TOKEN, OWNERS, () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);
        verify(client).revokeStrict("T1", TOKEN.token());
    }

    @Test
    void slackSaysThatALimitStoppedTheRemoval() {
        SlackOAuthClient client = mock(SlackOAuthClient.class);
        var adapter = new SlackResourceAdapter(
                new StaticListableBeanFactory(Map.of("slack", client)).getBeanProvider(SlackOAuthClient.class),
                resources);
        var limited = new SlackOAuthException("ratelimited", new ThrottleException(Instant.now()));
        when(client.botIdentity(TOKEN.token()))
                .thenReturn(new SlackOAuthClient.BotIdentity(true, "T1", "U1", null))
                .thenThrow(limited);
        doThrow(limited).when(client).revokeStrict("T1", TOKEN.token());

        assertThat(adapter.remove(BOT_TOKEN, OWNERS, () -> true)).isEqualTo(Removal.LIMITED);
        assertThat(adapter.remove(BOT_TOKEN, OWNERS, () -> fail("sent"))).isEqualTo(Removal.LIMITED);
    }

    @Test
    void githubTellsAFailedRequestFromAKeyThatCannotSign() {
        GitHubAppTokenService app = mock(GitHubAppTokenService.class);
        when(app.appId()).thenReturn(77L);
        when(app.isAppConfigured()).thenReturn(true);
        var adapter = new GitHubResourceAdapter(app);
        var cannotSign = wrapped(new IllegalStateException("Failed to sign"));
        var late = new IllegalStateException("Timeout on blocking read", new TimeoutException());
        doThrow(wrapped(unanswered()), wrapped(late), cannotSign).when(app).deleteInstallation(42L);

        for (int failure = 0; failure < 2; failure++) {
            assertThat(adapter.remove(INSTALLATION, List.of(), () -> true)).isEqualTo(Removal.AWAITING_CONFIRMATION);
        }
        assertThatThrownBy(() -> adapter.remove(INSTALLATION, List.of(), () -> true))
                .isSameAs(cannotSign);
        when(app.installation(42L)).thenThrow(cannotSign);
        assertThatThrownBy(() -> adapter.remove(INSTALLATION, List.of(), () -> fail("sent")))
                .isSameAs(cannotSign);
    }

    @Test
    void githubSaysThatALimitStoppedTheRemoval() {
        GitHubAppTokenService app = mock(GitHubAppTokenService.class);
        when(app.appId()).thenReturn(77L);
        when(app.isAppConfigured()).thenReturn(true);
        var adapter = new GitHubResourceAdapter(app);
        var limited = wrapped(new ThrottleException(Instant.now()));
        doThrow(limited).when(app).deleteInstallation(42L);

        assertThat(adapter.remove(INSTALLATION, List.of(), () -> true)).isEqualTo(Removal.LIMITED);
        when(app.installation(42L)).thenThrow(limited);
        assertThat(adapter.remove(INSTALLATION, List.of(), () -> fail("sent"))).isEqualTo(Removal.LIMITED);
    }

    /** A fault of Hephaestus must reach the dispatcher, which counts it. An adapter must not call it the provider's. */
    @Test
    void noAdapterReportsAFaultOfHephaestusAsAnAnswerOfTheProvider() {
        var fault = new IllegalStateException("not the provider");
        GitLabWebhookClient gitlab = mock(GitLabWebhookClient.class);
        when(gitlab.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenThrow(fault);
        OutlineWebhookClient outline = mock(OutlineWebhookClient.class);
        when(outline.listWebhookSubscriptions(anyString(), anyString())).thenThrow(fault);
        SlackOAuthClient slack = mock(SlackOAuthClient.class);
        when(slack.botIdentity(anyString())).thenThrow(fault);
        var slackAdapter = new SlackResourceAdapter(
                new StaticListableBeanFactory(Map.of("slack", slack)).getBeanProvider(SlackOAuthClient.class),
                resources);

        assertThatThrownBy(() -> gitlab(gitlab).remove(GROUP_HOOK, OWNERS, () -> true))
                .isSameAs(fault);
        assertThatThrownBy(() -> gitlab(gitlab).discoverRegistration(GROUP_REGISTRATION, OWNERS))
                .isSameAs(fault);
        assertThatThrownBy(() -> outline(outline).remove(SUBSCRIPTION, OWNERS, () -> true))
                .isSameAs(fault);
        assertThatThrownBy(() -> outline(outline).discoverRegistration(SUBSCRIPTION_REGISTRATION, OWNERS))
                .isSameAs(fault);
        assertThatThrownBy(() -> slackAdapter.remove(BOT_TOKEN, OWNERS, () -> true))
                .isSameAs(fault);
    }

    private GitLabResourceAdapter gitlab(@Nullable GitLabWebhookClient client) {
        var beans = new StaticListableBeanFactory();
        if (client != null) beans.addBean("client", client);
        return new GitLabResourceAdapter(beans.getBeanProvider(GitLabWebhookClient.class), resources, installation);
    }

    private OutlineResourceAdapter outline(@Nullable OutlineWebhookClient client) {
        var beans = new StaticListableBeanFactory();
        if (client != null) beans.addBean("client", client);
        return new OutlineResourceAdapter(
                beans.getBeanProvider(OutlineWebhookClient.class), resources, URLS, installation);
    }

    private static WebClientResponseException answer(int status) {
        return WebClientResponseException.create(status, "answer", HttpHeaders.EMPTY, new byte[0], null);
    }

    private static WebClientRequestException unanswered() {
        return new WebClientRequestException(
                new IOException("connection reset"),
                HttpMethod.DELETE,
                URI.create("https://provider.example.test"),
                HttpHeaders.EMPTY);
    }

    /** What the GitHub App client makes of each failure, also of its own. */
    private static UncheckedIOException wrapped(RuntimeException failure) {
        return new UncheckedIOException(new IOException("GitHub error", failure));
    }
}
