package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Verifies a delivery of a connection's own GitLab webhook. The webhook's {@code X-Gitlab-Token} must be a
 * {@link GitLabWebhookSecretToken} for exactly the connection, key and route that its address names. The inbox checks the
 * current connection under its lifecycle lock before it stores a verified delivery. {@code X-Gitlab-Instance} is
 * compared with the signed origin only to turn away a mismatch: it never selects a route.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitLabWebhookSignatureVerifier implements WebhookSignatureVerifier {

    public static final String PATH_PREFIX = "/webhooks/gitlab/connections/";

    /** What follows {@code /webhooks/gitlab}: {@code /connections/<connectionId>/<keyId>/<routeId>}. */
    private static final Pattern PATH = Pattern.compile("/connections/([1-9][0-9]{0,17})/([^/]+)/([^/]+)");

    private final GitLabWebhookSecretToken gitLabWebhookSecretToken;
    private final GitLabSubjectKeyDeriver deriver;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public VerificationResult verify(WebhookRequest request) {
        String token = header(request.headers(), "x-gitlab-token");
        if (token == null) return new VerificationResult.MissingSignature();
        var address = PATH.matcher(request.path());
        if (!address.matches()) return new VerificationResult.Invalid("unknown-address");
        long connectionId = Long.parseLong(address.group(1));
        Optional<GitLabWebhookRoute> proved =
                gitLabWebhookSecretToken.verify(token, connectionId, address.group(2), address.group(3));
        if (proved.isEmpty() && gitLabWebhookSecretToken.isOfEarlierVersion(token, connectionId, address.group(2))) {
            return new VerificationResult.EarlierVersion();
        }
        if (proved.isEmpty()) return new VerificationResult.Invalid("route-credential, connectionId=" + connectionId);
        GitLabWebhookRoute route = proved.get();
        String instance = header(request.headers(), "x-gitlab-instance");
        if (instance != null && !ScmOrigin.serverUrl(instance).equals(Optional.of(route.providerOrigin()))) {
            return new VerificationResult.Invalid("instance-mismatch, connectionId=" + connectionId);
        }
        return new VerificationResult.Verified(
                () -> deriver.deriveConnectionDedupKey(connectionId, request.body(), request.headers()), payload -> {
                    if (!route.covers(payload)) {
                        throw new IllegalArgumentException("A project webhook sends only its own project");
                    }
                    return new VerifiedEvent(
                            deriver.deriveConnectionSubject(connectionId, payload),
                            route.sender(),
                            false,
                            route.headers());
                });
    }

    private static @Nullable String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null
                    && entry.getKey().toLowerCase(Locale.ROOT).equals(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
