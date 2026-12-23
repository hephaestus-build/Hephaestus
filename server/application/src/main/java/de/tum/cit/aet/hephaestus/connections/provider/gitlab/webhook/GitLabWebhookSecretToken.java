package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.webhook.RoutingKeys;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The bearer token a connection-scoped GitLab webhook sends as {@code X-Gitlab-Token}: an HS256 JWS signed with
 * {@code hephaestus.webhook.routing.secret} that binds one connection, its workspace, the configured GitLab origin,
 * the connected group, the registration that created the webhook, the webhook itself and, for a project webhook, its project.
 * The signature proves what the token names. Whether the connection still holds that webhook is decided under its
 * lifecycle lock, before the delivery is stored; the server re-checks the other claims before it handles the delivery.
 *
 * <p>The webhook URL carries the signing key's fingerprint and a route id, a MAC over exactly the claims the token binds.
 * A token is deterministic for its route and key, so a webhook's URL names its credential: when the key or any bound claim
 * changes the URL changes too, a new webhook is registered, and no registration ever rewrites the token of an existing
 * one.
 */
@Component
public class GitLabWebhookSecretToken {

    static final String ISSUER = "hephaestus";
    static final String AUDIENCE = "hephaestus:gitlab-webhook";
    static final JOSEObjectType TYPE = new JOSEObjectType("hephaestus-gitlab-route+jwt");

    /** Far below GitLab's 8192-character token limit, so a registered token is never truncated or rejected. */
    static final int MAX_TOKEN_LENGTH = 2048;

    static final int MAX_GROUP_PATH_LENGTH = 512;

    private static final String CLAIM_WORKSPACE = "wid";
    private static final String CLAIM_ORIGIN = "origin";
    private static final String CLAIM_GROUP_ID = "gid";
    private static final String CLAIM_GROUP_PATH = "gpath";
    private static final String CLAIM_REGISTRATION = "reg";
    private static final String CLAIM_HOOK = "hook";
    private static final String CLAIM_PROJECT_ID = "pid";
    private static final Set<String> CLAIMS = Set.of(
            "iss",
            "aud",
            "sub",
            CLAIM_WORKSPACE,
            CLAIM_ORIGIN,
            CLAIM_GROUP_ID,
            CLAIM_GROUP_PATH,
            CLAIM_REGISTRATION,
            CLAIM_HOOK);
    /** What 1.0 release candidates and the releases before them signed: the owner of the webhook, and not the webhook. */
    private static final Set<String> EARLIER_CLAIMS =
            Set.of("iss", "aud", "sub", CLAIM_WORKSPACE, CLAIM_ORIGIN, CLAIM_GROUP_ID, CLAIM_GROUP_PATH);

    private static final Set<String> HEADER_PARAMETERS = Set.of("alg", "typ", "kid");
    private static final Pattern POSITIVE_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final int ROUTE_ID_LENGTH = 22;

    /** A token for one route and the URL path segments that name it: {@code {keyId}/{routeId}}. */
    public record Issued(String token, String keyId, String routeId) {

        @Override
        public String toString() {
            return "Issued[token=<redacted>, keyId=" + keyId + ", routeId=" + routeId + "]";
        }
    }

    private final RoutingKeys keys;

    public GitLabWebhookSecretToken(WebhookProperties properties) {
        WebhookProperties.Routing routing = properties.routing();
        this.keys = new RoutingKeys(routing, "hephaestus-gitlab-route-key");
    }

    /** Whether new connection-scoped webhooks can be registered. */
    public boolean isConfigured() {
        return keys.current().isPresent();
    }

    /** Whether {@code keyId} names a key the receiver still accepts. */
    public boolean isAccepted(String keyId) {
        return keys.accepted(keyId).isPresent();
    }

    /** Whether {@code keyId} and {@code routeId}, from a webhook's URL, name {@code route} under an accepted key. */
    public boolean names(String keyId, String routeId, GitLabWebhookRoute route) {
        return keys.accepted(keyId).filter(key -> matches(key, routeId, route)).isPresent();
    }

    /**
     * Whether {@code keyId} and {@code routeId}, from a webhook's URL, name the owner of {@code route} as a 1.0 release
     * candidate named it: its connection, workspace, origin and group, without a registration or a webhook. It proves whose
     * webhook the URL is. It accepts no delivery: {@link #verify} refuses the token of such a webhook. Remove this with the
     * rc-to-1.0 cutover code (#4559).
     */
    public boolean namesReleaseCandidateHook(String keyId, String routeId, GitLabWebhookRoute route) {
        return keys.accepted(keyId)
                .map(key -> routeId(key, route.owner()))
                .filter(expected -> isSame(expected, routeId))
                .isPresent();
    }

    /** The token for {@code route} under the current key. */
    public Issued issue(GitLabWebhookRoute route) {
        RoutingKeys.Key key = keys.current()
                .orElseThrow(() -> new IllegalStateException("hephaestus.webhook.routing.secret is not configured"));
        if (!isWellFormed(route)) {
            throw new IllegalArgumentException("GitLab route cannot be signed: connectionId=" + route.connectionId());
        }
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256)
                .type(TYPE)
                .keyID(key.id())
                .build();
        var claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .subject(Long.toString(route.connectionId()))
                .claim(CLAIM_WORKSPACE, route.workspaceId())
                .claim(CLAIM_ORIGIN, route.providerOrigin())
                .claim(CLAIM_GROUP_ID, route.groupId())
                .claim(CLAIM_GROUP_PATH, route.groupPath())
                .claim(CLAIM_REGISTRATION, route.registration().toString())
                .claim(CLAIM_HOOK, route.hook().toString());
        if (route.projectId() != null) claims.claim(CLAIM_PROJECT_ID, route.projectId());
        SignedJWT jwt = new SignedJWT(header, claims.build());
        try {
            jwt.sign(new MACSigner(key.secret()));
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign GitLab route credential", e);
        }
        String token = jwt.serialize();
        if (token.length() > MAX_TOKEN_LENGTH) {
            throw new IllegalArgumentException(
                    "GitLab route credential too long: connectionId=" + route.connectionId());
        }
        return new Issued(token, key.id(), routeId(key, route));
    }

    /**
     * The route {@code token} proves, when it is a credential for exactly {@code connectionId}, signed by the accepted
     * key {@code keyId}, whose claims are the ones {@code routeId} names. Anything else — another connection's token, a
     * retired key, a different algorithm, type, issuer or audience, an extra header, a missing, extra or mistyped claim
     * — is empty.
     */
    public Optional<GitLabWebhookRoute> verify(
            @Nullable String token, long connectionId, String keyId, String routeId) {
        Optional<RoutingKeys.Key> key = keys.accepted(keyId);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        try {
            return signedClaims(token, key.get())
                    .flatMap(claims -> route(claims, connectionId))
                    .filter(route -> matches(key.get(), routeId, route));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * Whether this instance signed {@code token} for a webhook of {@code connectionId} before a token named its webhook.
     * It accepts no delivery: {@link #verify} refuses such a token. It only tells the webhook of an earlier version, which
     * the health check replaces after the upgrade, from a wrong secret. Remove this with the rc-to-1.0 cutover code (#4559).
     */
    public boolean isOfEarlierVersion(@Nullable String token, long connectionId, String keyId) {
        return keys.accepted(keyId)
                .flatMap(key -> signedClaims(token, key))
                .filter(claims -> EARLIER_CLAIMS.equals(claims.getClaims().keySet())
                        && Long.toString(connectionId).equals(claims.getSubject()))
                .isPresent();
    }

    /** The claims of {@code token} if {@code key} signed them for this purpose, whatever they name. */
    private static Optional<JWTClaimsSet> signedClaims(@Nullable String token, RoutingKeys.Key key) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            return Optional.empty();
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            JWSHeader header = jwt.getHeader();
            if (!HEADER_PARAMETERS.equals(header.getIncludedParams())
                    || !JWSAlgorithm.HS256.equals(header.getAlgorithm())
                    || !TYPE.equals(header.getType())
                    || !key.id().equals(header.getKeyID())
                    || !jwt.verify(new MACVerifier(key.secret()))) {
                return Optional.empty();
            }
            return Optional.of(jwt.getJWTClaimsSet());
        } catch (ParseException | JOSEException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<GitLabWebhookRoute> route(JWTClaimsSet claims, long connectionId) {
        Map<String, Object> values = claims.getClaims();
        var unscoped = new HashSet<>(values.keySet());
        boolean projectHook = unscoped.remove(CLAIM_PROJECT_ID);
        if (!unscoped.equals(CLAIMS)
                || !ISSUER.equals(values.get("iss"))
                || !List.of(AUDIENCE).equals(claims.getAudience())
                || !(values.get("sub") instanceof String subject)
                || !POSITIVE_ID.matcher(subject).matches()
                || Long.parseLong(subject) != connectionId
                || !(values.get(CLAIM_WORKSPACE) instanceof Long workspaceId)
                || !(values.get(CLAIM_GROUP_ID) instanceof Long groupId)
                || !(values.get(CLAIM_ORIGIN) instanceof String origin)
                || !(values.get(CLAIM_GROUP_PATH) instanceof String groupPath)
                || !(values.get(CLAIM_REGISTRATION) instanceof String registration)
                || !(values.get(CLAIM_HOOK) instanceof String hook)
                || (projectHook && !(values.get(CLAIM_PROJECT_ID) instanceof Long))) {
            return Optional.empty();
        }
        GitLabWebhookRoute route = new GitLabWebhookRoute(
                connectionId,
                workspaceId,
                origin,
                groupId,
                groupPath,
                GitLabWebhookRoute.canonicalId(registration),
                GitLabWebhookRoute.canonicalId(hook),
                (Long) values.get(CLAIM_PROJECT_ID));
        return isWellFormed(route) ? Optional.of(route) : Optional.empty();
    }

    private static boolean matches(RoutingKeys.Key key, String routeId, GitLabWebhookRoute route) {
        return isSame(routeId(key, route), routeId);
    }

    private static boolean isSame(String expected, String routeId) {
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII), routeId.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isWellFormed(GitLabWebhookRoute route) {
        return route.connectionId() > 0
                && route.workspaceId() > 0
                && route.groupId() > 0
                && (route.projectId() == null || route.projectId() > 0)
                && ScmOrigin.of(route.providerOrigin()).equals(Optional.of(route.providerOrigin()))
                && !route.groupPath().isBlank()
                && route.groupPath().length() <= MAX_GROUP_PATH_LENGTH
                && route.groupPath().chars().noneMatch(Character::isISOControl);
    }

    /** Names {@code route} under {@code key} without revealing the key: a MAC over exactly the claims a token binds. */
    private static String routeId(RoutingKeys.Key key, GitLabWebhookRoute route) {
        return routeId(key, route.canonical());
    }

    private static String routeId(RoutingKeys.Key key, String claims) {
        return key.mac("hephaestus-gitlab-route-id\n" + claims).substring(0, ROUTE_ID_LENGTH);
    }
}
