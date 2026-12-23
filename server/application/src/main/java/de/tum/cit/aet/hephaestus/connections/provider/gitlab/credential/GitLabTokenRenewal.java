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
            return new Look.Accepted(client.probe(credentials(token)).expiresAt());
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

    private static Credentials credentials(Token token) {
        var config = (GitLabConfig) token.config();
        return new Credentials(token.workspaceId(), GitLabCalls.serverUrlOf(config.serverUrl()), token.value());
    }

    private static NoAnswer noAnswer(WebClientResponseException failure) {
        int status = failure.getStatusCode().value();
        return new NoAnswer(status == HttpStatus.UNAUTHORIZED.value(), status);
    }
}
