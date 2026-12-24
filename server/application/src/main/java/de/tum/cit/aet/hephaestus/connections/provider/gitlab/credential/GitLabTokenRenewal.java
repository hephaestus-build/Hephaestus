package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.TokenRenewal;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The access token of a GitLab connection. GitLab ends the whole family of a token when somebody renews with one that
 * already ended.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class GitLabTokenRenewal implements TokenRenewal {
    private final GitLabTokenRotationClient client;
    private final GitLabTokenRotationProperties rotation;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Rule rule() {
        return new Rule(rotation.thresholdDays(), rotation.validityDays());
    }

    @Override
    public Look look(Token token) {
        try {
            var credentials = credentials(token);
            return new Look.Accepted(client.probe(credentials).expiresAt(), issuedToBot(token, credentials));
        } catch (WebClientResponseException failure) {
            return noAnswer(failure);
        }
    }

    @Override
    public Renewal renew(Token token, LocalDate expiresAt) {
        try {
            var rotated = client.rotateToken(credentials(token), expiresAt);
            return new Renewal.Renewed(rotated.token(), rotated.expiresAt());
        } catch (ProviderReply.ThrottleException limited) {
            return new Renewal.Limited();
        } catch (WebClientResponseException failure) {
            return noAnswer(failure);
        }
    }

    /** The user of a token never changes, so one answer is enough. No answer does not fail the look at the token. */
    private @Nullable Boolean issuedToBot(Token token, Credentials credentials) {
        var known = token.config().tokenMetadata();
        if (known != null && known.issuedToBot() != null) return known.issuedToBot();
        try {
            return client.belongsToProjectBot(credentials);
        } catch (RuntimeException failure) {
            log.warn(
                    "GitLab did not say whose access token the workspace uses: workspaceId={}, error={}",
                    token.workspaceId(),
                    failure.getClass().getSimpleName());
            return null;
        }
    }

    private static Credentials credentials(Token token) {
        var config = (GitLabConfig) token.config();
        return new Credentials(token.workspaceId(), GitLabCalls.serverUrlOf(config.serverUrl()), token.value());
    }

    private static NoAnswer noAnswer(WebClientResponseException failure) {
        int status = failure.getStatusCode().value();
        return new NoAnswer(status == HttpStatus.UNAUTHORIZED.value(), status);
    }
}
