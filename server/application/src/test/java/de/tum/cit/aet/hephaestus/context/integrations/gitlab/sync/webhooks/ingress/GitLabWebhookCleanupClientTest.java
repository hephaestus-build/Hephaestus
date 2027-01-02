package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionResources;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.platform.security.PrivateHostAllowlist;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.http.SsrfGuardedResolverGroup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class GitLabWebhookCleanupClientTest extends BaseUnitTest {
    private static final String OWN = "https://app.example/webhooks/gitlab/connections/7/";
    private static final List<WorkspaceConnectionRef> OWNERS =
            List.of(new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 7L));
    private final Map<Long, String> hooks = new LinkedHashMap<>();
    private final List<Long> deleted = new ArrayList<>();
    private boolean denyReads;
    private boolean limited;
    private boolean limitedRemovals;
    private boolean losePermissionDuringDelete;
    private boolean misleadingDelete404;
    private @Nullable String nextPage;

    private GitLabWebhookClient client() {
        return new GitLabWebhookClient(GitLabCallsFixture.answeredBy(mock(StoredCredentials.class), request -> {
            if (limited || (limitedRemovals && request.method().equals(HttpMethod.DELETE)))
                return Mono.just(
                        ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS).build());
            if (request.method().equals(HttpMethod.DELETE)) {
                String path = request.url().getPath();
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                if (losePermissionDuringDelete) {
                    denyReads = true;
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                }
                if (misleadingDelete404)
                    return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
                hooks.remove(id);
                deleted.add(id);
                return Mono.just(ClientResponse.create(HttpStatus.NO_CONTENT).build());
            }
            if (denyReads)
                return Mono.just(ClientResponse.create(HttpStatus.FORBIDDEN).build());
            int page = request.url().getQuery().endsWith("page=2") ? 2 : 1;
            List<Map<String, Object>> all = hooks.entrySet().stream()
                    .map(hook -> Map.<String, Object>of("id", hook.getKey(), "url", hook.getValue()))
                    .toList();
            int from = Math.min((page - 1) * 2, all.size());
            int to = Math.min(from + 2, all.size());
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .header("X-Next-Page", nextPage != null ? nextPage : to < all.size() ? "2" : "")
                    .body(JsonMapper.builder().build().writeValueAsString(all.subList(from, to)))
                    .build());
        }));
    }

    private GitLabResourceAdapter adapter() {
        return adapter(client());
    }

    private static GitLabResourceAdapter adapter(GitLabWebhookClient client) {
        var beans = new StaticListableBeanFactory();
        beans.addBean("client", client);
        var resources = mock(ConnectionResources.class);
        when(resources.removalCredential(any(), eq(OWNERS)))
                .thenReturn(Optional.of(new BearerToken("test-token", null)));
        return new GitLabResourceAdapter(
                beans.getBeanProvider(GitLabWebhookClient.class),
                beans.getBeanProvider(GitLabTokenRotationClient.class),
                resources,
                new InstanceWebhooksFixture(
                        new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://app.example")))));
    }

    private static ProviderResource target() {
        return target(3L);
    }

    private static ProviderResource target(long hook) {
        return new ProviderResource(
                IntegrationKind.GITLAB,
                "https://gitlab.example",
                ProviderResource.ResourceType.GROUP_HOOK,
                "42",
                Long.toString(hook),
                ProviderResource.fingerprint(OWN + "key/route"));
    }

    @Test
    void shouldFindOwnedHooksOnLaterPagesAndPreserveOtherConnections() {
        hooks.put(1L, "https://other.example/webhooks/gitlab/connections/7/key/route");
        hooks.put(2L, "https://app.example/webhooks/gitlab/connections/70/key/route");
        hooks.put(3L, OWN + "key/route");

        assertThat(adapter().remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.TERMINAL_SUCCESS);

        assertThat(hooks.keySet()).containsExactly(1L, 2L);
        assertThat(deleted).containsExactly(3L);
    }

    @Test
    void shouldNotDeleteAHookWithoutRecordedOwnership() {
        hooks.put(3L, OWN + "key/route");
        var unowned = new ProviderResource(
                target().kind(), target().origin(), target().type(), target().parentId(), target().resourceId(), null);

        assertThat(adapter().remove(unowned, OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.NEEDS_AUTHORIZATION);

        assertThat(hooks).containsKey(3L);
        assertThat(deleted).isEmpty();
    }

    @Test
    void shouldNotConfirmDeletionWhenTheTokenLosesGroupAccess() {
        hooks.put(3L, OWN + "key/route");
        losePermissionDuringDelete = true;

        assertThat(adapter().remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.AWAITING_CONFIRMATION);
        assertThat(hooks).containsKey(3L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"next", "1"})
    void shouldNotConfirmDeletionFromAListingWhoseNextPageIsUnreadable(String header) {
        hooks.put(3L, OWN + "key/route");
        nextPage = header;

        assertThat(adapter().remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.AWAITING_CONFIRMATION);
        assertThat(deleted).isEmpty();
    }

    @Test
    void shouldNotConfirmAMisleading404WhileTheHookRemainsListed() {
        hooks.put(3L, OWN + "key/route");
        misleadingDelete404 = true;

        assertThat(adapter().remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.AWAITING_CONFIRMATION);
        assertThat(hooks).containsKey(3L);
    }

    @Test
    void shouldTryTheRemovalAgainAfterALimit() {
        hooks.put(3L, OWN + "key/route");
        limited = true;

        assertThat(adapter().remove(target(), OWNERS, () -> true)).isEqualTo(ProviderResourceAdapter.Removal.LIMITED);
        assertThat(hooks).containsKey(3L);
    }

    /** The permit counts the removal as sent, and a second sent removal waits for the confirmation of an admin. */
    @Test
    void shouldNotAskForThePermitWhileALimitHoldsTheRemovalBack() {
        hooks.put(3L, OWN + "key/route");
        hooks.put(4L, OWN + "key/route");
        limitedRemovals = true;
        var adapter = adapter();
        var permitted = new ArrayList<Long>();

        assertThat(adapter.remove(target(3L), OWNERS, () -> permitted.add(3L)))
                .isEqualTo(ProviderResourceAdapter.Removal.LIMITED);
        limitedRemovals = false;
        assertThat(adapter.remove(target(4L), OWNERS, () -> permitted.add(4L)))
                .isEqualTo(ProviderResourceAdapter.Removal.LIMITED);

        assertThat(permitted).containsExactly(3L);
        assertThat(deleted).isEmpty();
    }

    /** An operator took the private host of a connection off the list while its removal was open. */
    @Test
    void shouldNameTheAddressWhenTheServerNoLongerAcceptsIt() {
        var gitlab = mock(GitLabClient.class);
        when(gitlab.ofToken(any(), any())).thenThrow(new IllegalArgumentException("private host"));
        var adapter = adapter(new GitLabWebhookClient(gitlab));

        assertThat(adapter.remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.ADDRESS_REFUSED);
        assertThat(adapter.discoverRegistration(target(), OWNERS))
                .isEqualTo(new ProviderResourceAdapter.Discovery.Unconfirmed());
    }

    /** The name of a private host passes the check of the address, and the guard refuses it when the call connects. */
    @Test
    void shouldNameTheAddressWhenTheGuardRefusesTheHostBehindAName() throws UnknownHostException {
        var address = new InetSocketAddress(InetAddress.getByName("10.0.0.9"), 443);
        var blocked = Objects.requireNonNull(
                SsrfGuardedResolverGroup.blockedReason("gitlab.example", address, false, PrivateHostAllowlist.NONE));
        var client = new GitLabWebhookClient(GitLabCallsFixture.answeredBy(
                mock(StoredCredentials.class),
                request -> Mono.error(
                        new WebClientRequestException(blocked, request.method(), request.url(), request.headers()))));

        assertThat(adapter(client).remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.ADDRESS_REFUSED);
    }

    @Test
    void shouldNotBlameTheAddressWhenTheHostHasNone() {
        var client = new GitLabWebhookClient(GitLabCallsFixture.answeredBy(
                mock(StoredCredentials.class),
                request -> Mono.error(new WebClientRequestException(
                        new UnknownHostException("gitlab.example"),
                        request.method(),
                        request.url(),
                        request.headers()))));

        assertThat(adapter(client).remove(target(), OWNERS, () -> true))
                .isEqualTo(ProviderResourceAdapter.Removal.AWAITING_CONFIRMATION);
    }

    @Test
    void shouldSendNothingWhenThePermitIsRefused() {
        hooks.put(3L, OWN + "key/route");

        assertThat(adapter().remove(target(), OWNERS, () -> false))
                .isEqualTo(ProviderResourceAdapter.Removal.CANCELLED);

        assertThat(deleted).isEmpty();
    }
}
