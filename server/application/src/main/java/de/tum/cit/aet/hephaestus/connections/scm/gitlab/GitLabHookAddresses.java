package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.egress.InstallationWebhooks;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The address and the token of each hook of a connection, and what the address of a hook at GitLab says about it. The
 * token never leaves this class except in a {@link Draft}.
 */
@Component
class GitLabHookAddresses {
    private final PublicApiUrls publicApiUrls;
    private final GitLabRouteCredential routeCredential;
    private final InstallationWebhooks installationWebhooks;

    GitLabHookAddresses(
            PublicApiUrls publicApiUrls,
            GitLabRouteCredential routeCredential,
            InstallationWebhooks installationWebhooks) {
        this.publicApiUrls = publicApiUrls;
        this.routeCredential = routeCredential;
        this.installationWebhooks = installationWebhooks;
    }

    /** A hook that GitLab does not have yet: its identity, and the URL and token that name it. */
    record Draft(UUID registration, UUID id, @Nullable Long projectId, String url, String token) {
        String ownershipHash() {
            return ProviderResourceAdapter.fingerprint(url);
        }

        Hook created(long nativeId) {
            return new Hook(id, projectId, Long.toString(nativeId), ownershipHash());
        }

        @Override
        public String toString() {
            return "Draft[hook=" + id + "]";
        }
    }

    enum HookState {
        /** Named by the current key and settings, and enabled at GitLab. */
        CURRENT,
        /** The receiver still accepts it until its replacement is stored. */
        OUTDATED,
        /** It delivers nothing that the receiver accepts. */
        BROKEN,
        /** A server with a newer key registered it. */
        UNKNOWN_KEY,
        /** It posts to another public address, and no confirmed move makes it this installation's. */
        ELSEWHERE;

        /** The result for a stored hook that another server can be using. This server leaves it, and its set, alone. */
        Optional<WebhookSetupResult> leftAlone() {
            return switch (this) {
                case UNKNOWN_KEY ->
                    Optional.of(WebhookSetupResult.skipped(WebhookSetupResult.Reason.ROUTING_KEY_UNKNOWN));
                case ELSEWHERE ->
                    Optional.of(WebhookSetupResult.skipped(WebhookSetupResult.Reason.OTHER_PUBLIC_ADDRESS));
                case CURRENT, OUTDATED, BROKEN -> Optional.empty();
            };
        }
    }

    /** Whether this server can name new hooks. */
    boolean isConfigured() {
        return routeCredential.isConfigured();
    }

    Draft draft(GitLabHookTarget target, UUID registration, @Nullable Long projectId) {
        UUID id = UUID.randomUUID();
        GitLabRouteCredential.Issued issued = routeCredential.issue(target.route(registration, id, projectId));
        return new Draft(registration, id, projectId, hookUrl(target, issued), issued.token());
    }

    private String hookUrl(GitLabHookTarget target, GitLabRouteCredential.Issued issued) {
        return connectionWebhookUrl(target.connectionId()) + issued.keyId() + "/" + issued.routeId();
    }

    /** The URL that a stored hook has under the current key and the connection's current settings. */
    String expectedUrl(GitLabHookTarget target, HookSet set, Hook hook) {
        return hookUrl(
                target,
                routeCredential.issue(
                        target.route(Objects.requireNonNull(set.registration()), hook.id(), hook.projectId())));
    }

    /** What GitLab reports of a stored hook. While no address is stored, this hook decides which one it is. */
    HookState state(GitLabHookTarget target, HookSet set, Hook hook, Optional<WebhookInfo> reported) {
        if (reported.isEmpty()) return HookState.BROKEN;
        WebhookInfo live = reported.get();
        installationWebhooks.decideBy(live.url());
        if (!installationWebhooks.recognizes(live.url())) return HookState.ELSEWHERE;
        String[] named = ownRoute(live.url(), target.connectionId()).orElse(null);
        if (named == null) return HookState.BROKEN;
        if (!routeCredential.isAccepted(named[0])) return HookState.UNKNOWN_KEY;
        if (live.isDisabled()) return HookState.BROKEN;
        if (live.url().equals(expectedUrl(target, set, hook))
                && ProviderResourceAdapter.fingerprint(live.url()).equals(hook.ownershipHash())) {
            return HookState.CURRENT;
        }
        return routeCredential.names(
                        named[0],
                        named[1],
                        target.route(Objects.requireNonNull(set.registration()), hook.id(), hook.projectId()))
                ? HookState.OUTDATED
                : HookState.BROKEN;
    }

    /**
     * Whether {@code url} is exactly the one that a release candidate gave this connection, under an accepted key. After
     * a confirmed move, the same route at the old address is that hook too.
     */
    boolean isReleaseCandidateHook(GitLabHookTarget target, HookSet set, Hook hook, String url) {
        var route = target.route(Objects.requireNonNull(set.registration()), hook.id(), null);
        return installationWebhooks.recognizes(url)
                && ownRoute(publicApiUrls.atOwnOrigin(url), target.connectionId())
                        .filter(named -> routeCredential.namesReleaseCandidateHook(named[0], named[1], route))
                        .isPresent();
    }

    /** The key id and the route id in {@code url} when it is one of this connection's own hooks. */
    private Optional<String[]> ownRoute(String url, long connectionId) {
        String prefix = connectionWebhookUrl(connectionId);
        if (!url.startsWith(prefix)) {
            return Optional.empty();
        }
        String[] segments = url.substring(prefix.length()).split("/", -1);
        return segments.length == 2 ? Optional.of(segments) : Optional.empty();
    }

    private String connectionWebhookUrl(long connectionId) {
        return publicApiUrls
                .originUri(GitLabConnectionWebhookController.PATH_PREFIX + "{connectionId}/", connectionId)
                .toString();
    }
}
