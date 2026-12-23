package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackProperties;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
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

    /** Errors of {@code auth.test} that Slack documents as its own failure, a limit or a migration that ends. */
    private static final Set<String> SHORT_FAILURES = Set.of(
            "fatal_error",
            "internal_error",
            "ratelimited",
            "rate_limited",
            "request_timeout",
            "service_unavailable",
            "team_added_to_org");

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
        BotIdentity identity = authTest(token);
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

    private BotIdentity authTest(String token) {
        BotIdentity identity = restClient
                .post()
                .uri("/api/auth.test")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .retrieve()
                .body(BotIdentity.class);
        if (identity == null) throw new SlackOAuthException("bot_identity_unavailable");
        return identity;
    }

    /**
     * What Slack says about this token of {@code teamId}. No answer, a failure that passes, and an answer that accepts
     * the token for another team are exceptions: a later try can say more.
     *
     * <p>Only {@link SlackTokenAnswer#ENDED} proves a removal. Slack also sends {@code invalid_auth} for an app that is
     * still installed, when the app does not allow the address of this server (Slack's "Restrict IP addresses"). Every
     * other error of Slack, also one that it adds later, is {@link SlackTokenAnswer#REFUSED}: no try changes it, so an
     * admin has to see it.
     */
    public TokenCheck check(String teamId, BearerToken token) {
        BotIdentity identity = authTest(token.token());
        if (identity.ok()) {
            if (!teamId.equals(identity.teamId())) throw new SlackOAuthException("token_of_another_team");
            return new TokenCheck(SlackTokenAnswer.ACCEPTED, null);
        }
        String error = identity.error();
        if (error == null || SHORT_FAILURES.contains(error))
            throw new SlackOAuthException(error == null ? "unknown" : error);
        var answer = SlackTokenAnswer.of(error);
        return new TokenCheck(answer == SlackTokenAnswer.OTHER ? SlackTokenAnswer.REFUSED : answer, error);
    }

    /**
     * @param answer never {@link SlackTokenAnswer#OTHER}
     * @param error Slack's own word for an answer that does not accept the token
     */
    public record TokenCheck(
            SlackTokenAnswer answer, @Nullable String error) {}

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

        @Override
        public String toString() {
            return "OAuthV2Access[ok=" + ok + ", error=" + error + ", accessToken=***, team=" + team
                    + ", refreshToken=***]";
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Team(
                @JsonProperty("id") @Nullable String id,
                @JsonProperty("name") @Nullable String name) {}
    }
}
