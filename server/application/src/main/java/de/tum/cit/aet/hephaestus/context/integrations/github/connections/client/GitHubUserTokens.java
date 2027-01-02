package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExempt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExemption;
import de.tum.cit.aet.hephaestus.platform.security.http.WebClientConnectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Exchanges the code of a person who authorized the App. This address belongs to GitHub's website, not to its API, so
 * none of the API's limits count it.
 *
 * @see <a href="https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-user-access-token-for-a-github-app">Generating a user access token for a GitHub App</a>
 */
@Component
@EgressExempt(EgressExemption.OAUTH_CONTROL_PLANE)
public class GitHubUserTokens {
    private static final String ADDRESS = "https://github.com/login/oauth/access_token";

    private final GitHubProperties.App app;
    private final WebClient web;

    GitHubUserTokens(GitHubProperties properties, WebClient.Builder webClients) {
        this.app = properties.app();
        this.web = webClients.clientConnector(WebClientConnectors.systemDns()).build();
    }

    /** Whether the App has the client credentials without which GitHub exchanges no code. */
    public boolean isConfigured() {
        return app.hasUserAuthorization();
    }

    /** Sends the code once, because GitHub takes it once. A refusal of the code is an answer too. */
    public @Nullable Answer exchange(String code) {
        String clientId = app.clientId();
        String clientSecret = app.clientSecret();
        if (clientId == null || clientSecret == null) {
            throw new IllegalStateException("GitHub App client credentials are not configured");
        }
        return web.post()
                .uri(ADDRESS)
                .accept(MediaType.APPLICATION_JSON)
                .body(BodyInserters.fromFormData("client_id", clientId)
                        .with("client_secret", clientSecret)
                        .with("code", code))
                .retrieve()
                .bodyToMono(Answer.class)
                .block(WebClientConnectors.READ_TIMEOUT);
    }

    /** GitHub answers a bad or used code with the status 200 and an {@code error}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Answer(
            @JsonProperty("access_token") @Nullable String accessToken,
            @JsonProperty("error") @Nullable String error) {
        /** Without the token, because this text can reach a log line. */
        @Override
        public String toString() {
            return "Answer[accessToken=***, error=" + error + "]";
        }
    }
}
