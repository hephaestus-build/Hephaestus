package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExempt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExemption;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

/**
 * Client for what GitLab lets an access token do with itself: read it, rotate it and revoke it.
 *
 * <p>Uses the GitLab {@code /personal_access_tokens/self} endpoints to check
 * token expiry and rotate tokens before they expire. The self-rotation API
 * immediately revokes the old token and returns a new one.
 *
 * <p><b>Token family security:</b> GitLab tracks token families. If a revoked
 * token is used to attempt another rotation, GitLab revokes <em>all</em> tokens in the family.
 * This makes it critical to persist the new token immediately after rotation.
 *
 * @see <a href="https://docs.gitlab.com/ee/api/personal_access_tokens.html#rotate-a-personal-access-token">GitLab PAT Rotation</a>
 */
@Service
@EgressExempt(EgressExemption.OAUTH_CONTROL_PLANE)
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GitLabTokenRotationClient {

    private static final Logger log = LoggerFactory.getLogger(GitLabTokenRotationClient.class);

    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final String SELF_TOKEN_ENDPOINT = "/personal_access_tokens/self";
    private static final ParameterizedTypeReference<Map<String, Object>> FIELDS = new ParameterizedTypeReference<>() {};

    /** Names the operation, because its limit has that name. */
    private static final String USER_TYPE = "query GetTokenUserType { currentUser { type } }";

    /** GitLab makes a user of this type for each group and each project access token, and for nothing else. */
    private static final String PROJECT_BOT = "PROJECT_BOT";

    private final GitLabClient gitlab;

    /** Frozen together from the connection that authorized this check. Never resolve a newer token between calls. */
    public record Credentials(long workspaceId, String serverUrl, String token) {
        @Override
        public String toString() {
            return "Credentials[workspaceId=" + workspaceId + "]";
        }
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("GitLab token HTTP calls require no active database transaction");
    }

    /**
     * Retrieves information about the PAT used for the given scope.
     *
     * @param creds the frozen connection credential
     * @return the token ID, acting GitLab user ID and expiry date
     */
    public TokenInfo probe(Credentials creds) {
        requireNoTransaction();

        Map<String, Object> response = gitlab.ofToken(creds.serverUrl(), creds.token())
                .read(REQUEST_TIMEOUT, FIELDS, SELF_TOKEN_ENDPOINT)
                .getBody();

        if (response == null) {
            throw new IllegalStateException("Empty response from GitLab token self-introspection");
        }

        long id = positiveId(response.get("id"), "id");
        long actingUserId = positiveId(response.get("user_id"), "user_id");
        if (!response.containsKey("expires_at")) {
            throw new IllegalStateException(
                    "GitLab token introspection did not report expiry: scopeId=" + creds.workspaceId());
        }
        String expiresAtStr = (String) response.get("expires_at");
        LocalDate expiresAt = expiresAtStr != null ? LocalDate.parse(expiresAtStr) : null;

        return new TokenInfo(id, actingUserId, expiresAt);
    }

    /**
     * Whether the token is a group or project access token. A bot user of another kind, such as a service account, has a
     * type of its own, although the REST API calls each of them a bot.
     *
     * @throws IllegalStateException if GitLab does not name the type, as each version before 17.7
     * @see <a href="https://docs.gitlab.com/api/graphql/reference/enums/#usertype">GitLab UserType</a>
     * @see <a href="https://docs.gitlab.com/api/graphql/reference/objects/#currentuser">GitLab CurrentUser.type</a>
     */
    public boolean belongsToProjectBot(Credentials creds) {
        requireNoTransaction();

        ClientGraphQlResponse response = gitlab.ofToken(creds.serverUrl(), creds.token())
                .graphQl(REQUEST_TIMEOUT)
                .document(USER_TYPE)
                .execute()
                .block();
        String type =
                response == null ? null : response.field("currentUser.type").getValue();
        if (type == null) {
            throw new IllegalStateException("GitLab did not name the user type of the token");
        }
        return PROJECT_BOT.equals(type);
    }

    /**
     * Revokes the token that it sends. GitLab lets a token of any scope do so. One call sends the request at most
     * once, and after an outage it may have arrived.
     *
     * @param guard asked as the last step before the request leaves
     * @return whether GitLab confirmed the revocation
     * @see <a href="https://docs.gitlab.com/api/personal_access_tokens/#self-revoke">GitLab self-revoke</a>
     */
    public boolean revokeToken(Credentials creds, ProviderWriteGuard guard) {
        requireNoTransaction();

        return gitlab.ofToken(creds.serverUrl(), creds.token())
                        .send(
                                REQUEST_TIMEOUT,
                                guard,
                                "gitlab.token.revoke",
                                HttpMethod.DELETE,
                                null,
                                Void.class,
                                SELF_TOKEN_ENDPOINT)
                        .getStatusCode()
                        .value()
                == 204;
    }

    private static long positiveId(@Nullable Object value, String field) {
        if (value instanceof Integer id && id > 0) return id.longValue();
        if (value instanceof Long id && id > 0) return id;
        throw new IllegalStateException("GitLab token introspection returned no valid " + field);
    }

    /**
     * Rotates the PAT used for the given scope.
     *
     * <p><b>WARNING:</b> The old token is <em>immediately</em> revoked. The caller
     * must persist the returned token value before making any further API calls.
     *
     * @param creds     the frozen connection credential
     * @param expiresAt new expiry date for the rotated token
     * @return the new token value and expiry date
     */
    public RotatedToken rotateToken(Credentials creds, LocalDate expiresAt) {
        requireNoTransaction();

        // The caller asked the restore hold and the public address before it decided to rotate.
        JsonNode response = gitlab.ofToken(creds.serverUrl(), creds.token())
                .send(
                        REQUEST_TIMEOUT,
                        operation -> {},
                        "gitlab.token.rotate",
                        HttpMethod.POST,
                        Map.of("expires_at", expiresAt.toString()),
                        JsonNode.class,
                        SELF_TOKEN_ENDPOINT + "/rotate")
                .getBody();

        if (response == null) {
            throw new IllegalStateException("Empty response from GitLab token rotation");
        }

        String newToken = response.path("token").stringValue(null);
        if (newToken == null || newToken.isBlank()) {
            throw new IllegalStateException(
                    "GitLab rotation response missing 'token' field. Old token is revoked. Manual intervention required: scopeId="
                            + creds.workspaceId());
        }
        LocalDate newExpiresAt = response.path("expires_at")
                .stringValueOpt()
                .map(LocalDate::parse)
                .orElse(expiresAt);

        log.info("Rotated GitLab PAT: scopeId={}, newExpiresAt={}", creds.workspaceId(), newExpiresAt);
        return new RotatedToken(newToken, newExpiresAt);
    }

    /**
     * Token self-inspection result.
     *
     * @param id        the token ID
     * @param actingUserId the provider user who acts with this token
     * @param expiresAt expiry date (null if no expiry)
     */
    public record TokenInfo(
            long id, long actingUserId, @Nullable LocalDate expiresAt) {
        @Override
        public String toString() {
            return "TokenInfo[expiresAt=" + expiresAt + "]";
        }
    }

    /**
     * Result of a token rotation.
     *
     * @param token     the new token value (the old token is now revoked)
     * @param expiresAt the new expiry date
     */
    public record RotatedToken(String token, LocalDate expiresAt) {
        @Override
        public String toString() {
            return "RotatedToken[expiresAt=" + expiresAt + "]";
        }
    }
}
