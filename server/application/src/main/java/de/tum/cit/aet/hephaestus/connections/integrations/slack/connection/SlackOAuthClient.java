package de.tum.cit.aet.hephaestus.connections.integrations.slack.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.slack.api.methods.SlackApiException;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackCalls.Call;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.client.SlackClient;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExemption;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import okhttp3.FormBody;
import okhttp3.Headers;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The calls to Slack with a token that no active connection is known to hold: the sign-in, the check of a token and its
 * end. Each failure is a {@link SlackOAuthException}, also a limit. Secrets are never logged.
 */
@Component
@EgressExempt(EgressExemption.OAUTH_CONTROL_PLANE)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackOAuthClient {

    private static final Logger log = LoggerFactory.getLogger(SlackOAuthClient.class);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Errors of {@code auth.test} that Slack documents as its own failure, a limit or a migration that ends. */
    private static final Set<String> SHORT_FAILURES = Set.of(
            "fatal_error",
            "internal_error",
            "ratelimited",
            "rate_limited",
            "request_timeout",
            "service_unavailable",
            "team_added_to_org");

    private final SlackClient slack;
    private final String clientId;
    private final String clientSecret;

    public SlackOAuthClient(
            @Value("${hephaestus.integration.slack.client-id:}") String clientId,
            @Value("${hephaestus.integration.slack.client-secret:}") String clientSecret,
            SlackClient slack) {
        this.clientId = clientId == null ? "" : clientId;
        this.clientSecret = clientSecret == null ? "" : clientSecret;
        this.slack = slack;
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
        var form = new FormBody.Builder()
                .add("client_id", clientId)
                .add("client_secret", clientSecret)
                .add("code", code)
                .add("redirect_uri", redirectUri);
        OAuthV2Access response =
                answered(() -> slack.sendWith(null, null, post("oauth.v2.access", form)), OAuthV2Access.class);
        if (!response.ok()) {
            String error = response.error() == null ? "unknown" : response.error();
            log.warn("Slack oauth.v2.access returned ok=false: error={}", error);
            throw new SlackOAuthException(error);
        }
        return response;
    }

    public void revokeStrict(String teamId, String botToken) {
        if (botToken == null || botToken.isBlank()) {
            throw new SlackOAuthException("missing_token");
        }
        // This runs while a disconnect holds the lifecycle lock of the connection. It leaves once and ends in time.
        AuthResponse response = answered(
                () -> slack.sendWith(teamId, botToken, post("auth.revoke", new FormBody.Builder())),
                AuthResponse.class);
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
    public Set<String> grantedScopes(String teamId, String botToken) {
        Answer answer = answered(() -> slack.readWith(teamId, botToken, post("auth.test", new FormBody.Builder())));
        BotIdentity body = answer.as(BotIdentity.class);
        if (!body.ok()) {
            throw new SlackOAuthException(body.error() == null ? "unknown" : body.error());
        }
        if (!teamId.equals(body.teamId())) throw new SlackOAuthException("token_of_another_team");
        List<String> named = answer.headers().values("X-OAuth-Scopes");
        if (named.isEmpty()) {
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
        BotIdentity identity = authTest(null, token);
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

    private BotIdentity authTest(@Nullable String team, String token) {
        return answered(
                () -> slack.readWith(team, token, post("auth.test", new FormBody.Builder())), BotIdentity.class);
    }

    /** A whole answer with status 200. */
    private record Answer(Headers headers, String body) {
        /** Excludes the body, which can hold a token. */
        @Override
        public String toString() {
            return "Answer[]";
        }

        <T> T as(Class<T> type) {
            try {
                return JSON.readValue(body, type);
            } catch (JacksonException malformed) {
                throw new UnansweredException(malformed);
            }
        }
    }

    @FunctionalInterface
    private interface Request {
        Answer send() throws SlackApiException, IOException;
    }

    private static Call<Answer> post(String method, FormBody.Builder form) {
        return methods -> {
            try (var response = methods.runPostForm(form, method)) {
                String body = response.body().string();
                if (!response.isSuccessful()) throw new SlackApiException(response, "");
                return new Answer(response.headers(), body);
            }
        };
    }

    private static <T> T answered(Request request, Class<T> type) {
        return answered(request).as(type);
    }

    private static Answer answered(Request request) {
        try {
            return request.send();
        } catch (ThrottleException limited) {
            throw new SlackOAuthException("ratelimited", limited);
        } catch (SlackApiException | IOException failed) {
            log.warn("Slack gave no answer: error={}", failed.getClass().getSimpleName());
            throw new UnansweredException(failed);
        }
    }

    /** Slack gave no answer, so a later try can say more. */
    private static final class UnansweredException extends SlackOAuthException implements TransientFailure {
        private static final long serialVersionUID = 1L;

        UnansweredException(Throwable cause) {
            super("transport_failure", cause);
        }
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
        BotIdentity identity = authTest(teamId, token.token());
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
            @JsonProperty("error") @Nullable String error,
            @JsonProperty("url") @Nullable String url) {
        public BotIdentity(boolean ok, @Nullable String teamId, @Nullable String userId, @Nullable String error) {
            this(ok, teamId, userId, error, null);
        }
    }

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
