package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRegistrationResult;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.platform.egress.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The address and the token of each webhook of a connection, and what the address of a webhook at GitLab says about it. The
 * token never leaves this class except in a {@link Draft}.
 */
@Component
class GitLabWebhookAddresses {
    private final PublicApiUrls publicApiUrls;
    private final GitLabWebhookSecretToken webhookSecretToken;
    private final InstanceWebhooks instanceWebhooks;

    GitLabWebhookAddresses(
            PublicApiUrls publicApiUrls,
            GitLabWebhookSecretToken webhookSecretToken,
            InstanceWebhooks instanceWebhooks) {
        this.publicApiUrls = publicApiUrls;
        this.webhookSecretToken = webhookSecretToken;
        this.instanceWebhooks = instanceWebhooks;
    }

    /** A webhook that GitLab does not have yet: its identity, and the URL and token that name it. */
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
        /**
         * Nothing shows that the receiver accepts what it delivers. This is also the state of a webhook that names an
         * earlier path of the group, although the receiver accepts it: its URL holds only a digest of the path. The
         * stored fingerprint cannot tell it from a webhook of an earlier version, which the receiver refuses.
         */
        BROKEN,
        /** A server with a newer key registered it. */
        UNKNOWN_KEY,
        /** It posts to another public address, and no confirmed move makes it this instance's. */
        ELSEWHERE;

        /** The result for a stored webhook that another server can be using. This server leaves it, and its set, alone. */
        Optional<GitLabWebhookRegistrationResult> leftAlone() {
            return switch (this) {
                case UNKNOWN_KEY ->
                    Optional.of(GitLabWebhookRegistrationResult.skipped(
                            GitLabWebhookRegistrationResult.Reason.ROUTING_KEY_UNKNOWN));
                case ELSEWHERE ->
                    Optional.of(GitLabWebhookRegistrationResult.skipped(
                            GitLabWebhookRegistrationResult.Reason.OTHER_PUBLIC_ADDRESS));
                case CURRENT, OUTDATED, BROKEN -> Optional.empty();
            };
        }
    }

    /** Whether this server can name new webhooks. */
    boolean isConfigured() {
        return webhookSecretToken.isConfigured();
    }

    Draft draft(GitLabWebhookTarget target, UUID registration, @Nullable Long projectId) {
        UUID id = UUID.randomUUID();
        GitLabWebhookSecretToken.Issued issued = webhookSecretToken.issue(target.route(registration, id, projectId));
        return new Draft(registration, id, projectId, hookUrl(target, issued), issued.token());
    }

    private String hookUrl(GitLabWebhookTarget target, GitLabWebhookSecretToken.Issued issued) {
        return connectionWebhookUrl(target.connectionId()) + issued.keyId() + "/" + issued.routeId();
    }

    /** The URL that a stored webhook has under the current key and the connection's current settings. */
    String expectedUrl(GitLabWebhookTarget target, WebhookSet set, Hook hook) {
        return hookUrl(
                target,
                webhookSecretToken.issue(
                        target.route(Objects.requireNonNull(set.registration()), hook.id(), hook.projectId())));
    }

    /** What GitLab reports of a stored webhook. While no address is stored, this webhook decides which one it is. */
    HookState state(GitLabWebhookTarget target, WebhookSet set, Hook hook, Optional<WebhookInfo> reported) {
        if (reported.isEmpty()) return HookState.BROKEN;
        WebhookInfo live = reported.get();
        instanceWebhooks.decideBy(live.url());
        if (!instanceWebhooks.recognizes(live.url())) return HookState.ELSEWHERE;
        String[] named = ownRoute(live.url(), target.connectionId()).orElse(null);
        if (named == null) return HookState.BROKEN;
        if (!webhookSecretToken.isAccepted(named[0])) return HookState.UNKNOWN_KEY;
        if (live.isDisabled()) return HookState.BROKEN;
        if (live.url().equals(expectedUrl(target, set, hook))
                && ProviderResourceAdapter.fingerprint(live.url()).equals(hook.ownershipHash())) {
            return HookState.CURRENT;
        }
        return webhookSecretToken.names(
                        named[0],
                        named[1],
                        target.route(Objects.requireNonNull(set.registration()), hook.id(), hook.projectId()))
                ? HookState.OUTDATED
                : HookState.BROKEN;
    }

    /**
     * Whether {@code url} is exactly the one that a release candidate gave this connection, under an accepted key. After
     * a confirmed move, the same route at the old address is that webhook too.
     */
    boolean isReleaseCandidateHook(GitLabWebhookTarget target, WebhookSet set, Hook hook, String url) {
        var route = target.route(Objects.requireNonNull(set.registration()), hook.id(), null);
        return instanceWebhooks.recognizes(url)
                && ownRoute(publicApiUrls.atOwnOrigin(url), target.connectionId())
                        .filter(named -> webhookSecretToken.namesReleaseCandidateHook(named[0], named[1], route))
                        .isPresent();
    }

    /** The key id and the route id in {@code url} when it is one of this connection's own webhooks. */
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
                .originUri(GitLabWebhookSignatureVerifier.PATH_PREFIX + "{connectionId}/", connectionId)
                .toString();
    }
}
