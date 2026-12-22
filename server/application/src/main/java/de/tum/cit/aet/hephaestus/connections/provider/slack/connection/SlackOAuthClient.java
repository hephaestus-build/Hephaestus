package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackProperties;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Slack {@code oauth.v2.access} client — exchanges an auth code for a bot token.
 * Throws {@link SlackOAuthException} on transport, non-2xx, or {@code ok=false};
 * secrets are never logged.
 */
@Component
@EgressExempt(EgressExemption.OAUTH_CONTROL_PLANE)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackOAuthClient {

    private static final Logger log = LoggerFactory.getLogger(SlackOAuthClient.class);

    private static final String TOKEN_ENDPOINT = "/api/oauth.v2.access";

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final String clientId;
    private final String clientSecret;

    public SlackOAuthClient(
            @Value("${hephaestus.integration.slack.client-id:}") String clientId,
            @Value("${hephaestus.integration.slack.client-secret:}") String clientSecret,
            SlackProperties properties,
            RestClient.Builder restClients) {
        this.clientId = clientId == null ? "" : clientId;
        this.clientSecret = clientSecret == null ? "" : clientSecret;
        // A revoke runs while a disconnect holds the connection's lifecycle lock, so no call may wait without bound.
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(TIMEOUT);
        requests.setReadTimeout(TIMEOUT);
        this.restClient = restClients
                .requestFactory(requests)
                .baseUrl(properties.apiBase())
                .build();
    }

    /**
     * Exchange an authorisation {@code code} for an installation's bot token + team metadata.
     *
     * @throws SlackOAuthException on HTTP failure, malformed body, or {@code ok=false}.
     */
    public OAuthV2Access exchangeCode(String code, String redirectUri) {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw new SlackOAuthException("slack oauth client not configured");
        }
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("client_id", clientId);
        body.add("client_secret", clientSecret);
        body.add("code", code);
        body.add("redirect_uri", redirectUri);

        OAuthV2Access response;
        try {
            response = restClient
                    .post()
                    .uri(TOKEN_ENDPOINT)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(body)
                    .retrieve()
                    .body(OAuthV2Access.class);
        } catch (RestClientException e) {
            log.warn("Slack oauth.v2.access transport failure: {}", e.getClass().getSimpleName());
            throw new SlackOAuthException("transport_failure", e);
        }
        if (response == null) {
            throw new SlackOAuthException("empty_response");
        }
        if (!response.ok()) {
            String error = response.error() == null ? "unknown" : response.error();
            log.warn("Slack oauth.v2.access returned ok=false: error={}", error);
            throw new SlackOAuthException(error);
        }
        return response;
    }

    public void revokeStrict(String botToken) {
        if (botToken == null || botToken.isBlank()) {
            throw new SlackOAuthException("missing_token");
        }
        AuthResponse response;
        try {
            response = restClient
                    .post()
                    .uri("/api/auth.revoke")
                    .header("Authorization", "Bearer " + botToken)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .retrieve()
                    .body(AuthResponse.class);
        } catch (RestClientException e) {
            throw new SlackOAuthException("transport_failure", e);
        }
        if (response == null) {
            throw new SlackOAuthException("empty_response");
        }
        if (!response.ok()) {
            throw new SlackOAuthException(response.error() == null ? "unknown" : response.error());
        }
        if (!Boolean.TRUE.equals(response.revoked())) throw new SlackOAuthException("revocation_unconfirmed");
    }

    /**
     * The scopes that {@code botToken} holds. Slack names them in the {@code X-OAuth-Scopes} header of every Web API
     * response; {@code auth.test} needs no scope of its own.
     *
     * @throws SlackOAuthException with Slack's error, or with {@code scopes_not_reported} when Slack named no scopes:
     *     a missing header proves no missing scope
     */
    public Set<String> grantedScopes(String botToken) {
        ResponseEntity<AuthResponse> response;
        try {
            response = restClient
                    .post()
                    .uri("/api/auth.test")
                    .header("Authorization", "Bearer " + botToken)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .retrieve()
                    .toEntity(AuthResponse.class);
        } catch (RestClientException e) {
            throw new SlackOAuthException("transport_failure", e);
        }
        AuthResponse body = response.getBody();
        if (body == null) {
            throw new SlackOAuthException("empty_response");
        }
        if (!body.ok()) {
            throw new SlackOAuthException(body.error() == null ? "unknown" : body.error());
        }
        List<String> named = response.getHeaders().get("X-OAuth-Scopes");
        if (named == null) {
            throw new SlackOAuthException("scopes_not_reported");
        }
        return named.stream()
                .flatMap(value -> Arrays.stream(value.split(",")))
                .map(String::strip)
                .filter(scope -> !scope.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The bot identity is required before an OAuth result can be adopted. */
    public BotIdentity botIdentity(String token) {
        BotIdentity identity = restClient
                .post()
                .uri("/api/auth.test")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .retrieve()
                .body(BotIdentity.class);
        if (identity == null) throw new SlackOAuthException("bot_identity_unavailable");
        if (!identity.ok()) {
            String code = switch (identity.error()) {
                case "token_revoked" -> "token_revoked";
                case "invalid_auth" -> "invalid_auth";
                case "account_inactive" -> "account_inactive";
                case null, default -> "bot_identity_unavailable";
            };
            throw new SlackOAuthException(code);
        }
        if (identity.teamId() == null || identity.userId() == null)
            throw new SlackOAuthException("bot_identity_unavailable");
        return identity;
    }

    /**
     * True only when Slack refuses this token as ended or as invalid, false only when Slack accepts it for {@code
     * teamId}. Any other answer, or none, is an exception: it proves neither.
     */
    public boolean isRevoked(String teamId, BearerToken token) {
        BotIdentity identity;
        try {
            identity = botIdentity(token.token());
        } catch (SlackOAuthException refused) {
            // Slack does not tie invalid_auth to a removal. This question comes only after a removal notice, or after
            // Slack answered a call that the token ended. The removal erases nothing at once, so a token that Slack
            // then refuses ends the connection too.
            if (SlackTokenAnswer.of(refused.error()) == SlackTokenAnswer.ENDED
                    || "invalid_auth".equals(refused.error())) return true;
            throw refused;
        }
        if (!teamId.equals(identity.teamId())) throw new SlackOAuthException("token_of_another_team");
        return false;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BotIdentity(
            @JsonProperty("ok") boolean ok,
            @JsonProperty("team_id") @Nullable String teamId,
            @JsonProperty("user_id") @Nullable String userId,
            @JsonProperty("error") @Nullable String error) {}

    /** Slack authentication status and its explicit revocation receipt. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthResponse(
            @JsonProperty("ok") boolean ok,
            @JsonProperty("error") @Nullable String error,
            @JsonProperty("revoked") @Nullable Boolean revoked) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OAuthV2Access(
            @JsonProperty("ok") boolean ok,
            @JsonProperty("error") @Nullable String error,
            @JsonProperty("access_token") @Nullable String accessToken,
            @JsonProperty("team") @Nullable Team team,
            @JsonProperty("expires_in") @Nullable Integer expiresIn,
            @JsonProperty("refresh_token") @Nullable String refreshToken,
            @JsonProperty("bot_user_id") @Nullable String botUserId) {
        public OAuthV2Access(
                boolean ok,
                @Nullable String error,
                @Nullable String accessToken,
                @Nullable Team team,
                @Nullable Integer expiresIn,
                @Nullable String refreshToken) {
            this(ok, error, accessToken, team, expiresIn, refreshToken, null);
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Team(
                @JsonProperty("id") @Nullable String id,
                @JsonProperty("name") @Nullable String name) {}
    }
}
