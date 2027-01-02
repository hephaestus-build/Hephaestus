package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
    /**
     * Hephaestus sends for at most {@link GitLabTokenRotationClient#REQUEST_TIMEOUT}. GitLab goes on without its client,
     * and by default it stops a request after 60 seconds. The rest is for clocks of two servers that differ.
     *
     * @see <a href="https://docs.gitlab.com/administration/operations/puma/#change-the-worker-timeout">GitLab request timeout</a>
     */
    private static final Duration LONGEST_RENEWAL = Duration.ofMinutes(2);

    private final GitLabTokenRotationClient client;
    private final GitLabTokenRotationProperties rotation;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Rule rule() {
        return new Rule(rotation.thresholdDays(), rotation.validityDays(), LONGEST_RENEWAL);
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
            return new Renewal.Renewed(new BearerToken(
                    rotated.token(), rotated.expiresAt().atStartOfDay().toInstant(ZoneOffset.UTC)));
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
        return new Credentials(
                token.workspaceId(),
                GitLabCalls.serverUrlOf(config.serverUrl()),
                token.credential().token());
    }

    private static NoAnswer noAnswer(WebClientResponseException failure) {
        int status = failure.getStatusCode().value();
        return new NoAnswer(status == HttpStatus.UNAUTHORIZED.value(), status);
    }
}
