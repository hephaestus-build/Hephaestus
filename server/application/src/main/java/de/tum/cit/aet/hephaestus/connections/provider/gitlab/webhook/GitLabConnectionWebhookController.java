package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.connections.provider.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives a connection-scoped GitLab group webhook. The webhook's {@code X-Gitlab-Token} must be a
 * {@link GitLabWebhookSecretToken} for exactly the connection, key and route named in the URL; nothing is read from the
 * database at this boundary. The inbox receiver checks the current connection under its lifecycle lock before it stores
 * a verified payload. {@code X-Gitlab-Instance} is
 * compared with the signed origin only to turn away a mismatch: it never selects a route.
 */
@RestController
@ConditionalOnServerRole
public class GitLabConnectionWebhookController implements CapabilityImplementation {

    public static final String PATH_PREFIX = "/webhooks/gitlab/connections/";

    private static final Logger log = LoggerFactory.getLogger(GitLabConnectionWebhookController.class);

    private final WebhookIngestPipeline pipeline;
    private final GitLabWebhookSecretToken token;
    private final GitLabSubjectKeyDeriver deriver;

    public GitLabConnectionWebhookController(
            WebhookIngestPipeline pipeline, GitLabWebhookSecretToken token, GitLabSubjectKeyDeriver deriver) {
        this.pipeline = pipeline;
        this.token = token;
        this.deriver = deriver;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Capability capability() {
        return Capability.WEBHOOK_INGEST;
    }

    @PostMapping(PATH_PREFIX + "{connectionId}/{keyId}/{routeId}")
    @PreAuthorize("permitAll()")
    public ResponseEntity<?> ingest(
            @PathVariable long connectionId,
            @PathVariable String keyId,
            @PathVariable String routeId,
            HttpServletRequest req)
            throws IOException {
        byte[] body = req.getInputStream().readAllBytes();
        Map<String, String> headers = WebhookIngestPipeline.readHeaders(req);
        Optional<GitLabWebhookRoute> route =
                token.verify(header(headers, "x-gitlab-token"), connectionId, keyId, routeId);
        if (route.isEmpty()) {
            log.warn("Rejected GitLab connection webhook: reason=invalidCredential, connectionId={}", connectionId);
            return WebhookIngestPipeline.problem(HttpStatus.UNAUTHORIZED, "invalid");
        }
        String instance = header(headers, "x-gitlab-instance");
        if (instance != null
                && !ScmOrigin.serverUrl(instance).equals(Optional.of(route.get().providerOrigin()))) {
            log.warn("Rejected GitLab connection webhook: reason=instanceMismatch, connectionId={}", connectionId);
            return WebhookIngestPipeline.problem(HttpStatus.UNAUTHORIZED, "invalid");
        }
        return pipeline.publishAuthenticated(
                IntegrationKind.GITLAB,
                body,
                headers,
                payload -> {
                    if (!route.get().covers(payload)) {
                        throw new IllegalArgumentException("A project webhook sends only its own project");
                    }
                    return deriver.deriveConnectionSubject(connectionId, payload);
                },
                deriver.deriveConnectionDedupKey(connectionId, body, headers),
                route.get().headers());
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
