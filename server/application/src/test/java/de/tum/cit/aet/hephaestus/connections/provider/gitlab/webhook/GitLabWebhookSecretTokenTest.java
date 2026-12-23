package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.connections.provider.RoutingKeys;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class GitLabWebhookSecretTokenTest {

    private static final String KEY = "routing-key-for-tests-0123456789abcdef-long-enough-for-hs512-signing";
    private static final String NEXT_KEY = "next-routing-key-for-tests-0123456789ab";
    private static final String ORIGIN = "https://gitlab.fixture.invalid";
    private static final UUID REGISTRATION = UUID.fromString("0a4f3c1e-7f5e-4a57-9d43-0f1d2c3b4a59");
    private static final UUID HOOK = UUID.fromString("5b1c9e2d-3a68-4f0b-8c7d-6e5f4a3b2c1d");
    private static final GitLabWebhookRoute ROUTE = route(7L, 3L, 42L);
    private static final String GROUP_PATH = "course.fixture.invalid/workshop";

    private static GitLabWebhookRoute route(long connectionId, long workspaceId, long groupId) {
        return new GitLabWebhookRoute(connectionId, workspaceId, ORIGIN, groupId, REGISTRATION, HOOK, null);
    }

    private static GitLabWebhookRoute route(UUID registration, UUID hook, @Nullable Long projectId) {
        return new GitLabWebhookRoute(7L, 3L, ORIGIN, 42L, registration, hook, projectId);
    }

    private static GitLabWebhookSecretToken credential(@Nullable String secret, @Nullable String previous) {
        return new GitLabWebhookSecretToken(new WebhookRoutingProperties(secret, previous));
    }

    @Test
    void shouldVerifyTheRouteItIssuedWhenConnectionKeyAndRouteMatch() {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(KEY, null);
        assertThat(gitLabWebhookSecretToken.isConfigured()).isTrue();

        GitLabWebhookSecretToken.Issued issued = gitLabWebhookSecretToken.issue(ROUTE);

        assertThat(gitLabWebhookSecretToken.verify(issued.token(), 7L, issued.keyId(), issued.routeId()))
                .contains(ROUTE);
        assertThat(gitLabWebhookSecretToken.issue(ROUTE)).isEqualTo(issued);
        assertThat(issued.token().length()).isLessThanOrEqualTo(GitLabWebhookSecretToken.MAX_TOKEN_LENGTH);
        assertThat(issued.toString()).doesNotContain(issued.token());
    }

    /** GitLab keeps the URL of each registered webhook. Another value would refuse its deliveries. */
    @Test
    void shouldNameARegisteredWebhookByTheSameKeyAndRoute() {
        GitLabWebhookSecretToken.Issued issued = credential(KEY, null).issue(ROUTE);

        assertThat(issued.keyId()).isEqualTo("cPrbPNh8IyzuxNgN");
        assertThat(issued.routeId()).isEqualTo("_pMoXUf9xToD3vSreGFvAl");
    }

    @Test
    void shouldNameEveryChangedRouteClaimWithAnotherRouteIdUnderTheSameKey() {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(KEY, null);
        GitLabWebhookSecretToken.Issued issued = gitLabWebhookSecretToken.issue(ROUTE);

        for (var changed : List.of(
                route(7L, 4L, 42L),
                route(7L, 3L, 43L),
                route(UUID.randomUUID(), HOOK, null),
                route(REGISTRATION, UUID.randomUUID(), null),
                route(REGISTRATION, HOOK, 7001L))) {
            GitLabWebhookSecretToken.Issued other = gitLabWebhookSecretToken.issue(changed);

            assertThat(other.keyId()).isEqualTo(issued.keyId());
            assertThat(other.routeId()).isNotEqualTo(issued.routeId());
            assertThat(gitLabWebhookSecretToken.verify(other.token(), 7L, other.keyId(), other.routeId()))
                    .contains(changed);
            assertThat(gitLabWebhookSecretToken.verify(issued.token(), 7L, issued.keyId(), other.routeId()))
                    .isEmpty();
            assertThat(gitLabWebhookSecretToken.verify(other.token(), 7L, other.keyId(), issued.routeId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldAcceptFromAProjectHookOnlyItsOwnProject() {
        var json = new JsonMapper();
        var project = route(REGISTRATION, HOOK, 7001L);

        assertThat(project.covers(json.readTree("{\"project\":{\"id\":7001}}"))).isTrue();
        assertThat(project.covers(json.readTree("{\"project_id\":7001}"))).isTrue();
        assertThat(project.covers(json.readTree("{\"project\":{\"id\":7002}}"))).isFalse();
        assertThat(project.covers(json.readTree("{\"project_id\":7001,\"project\":{\"id\":7002}}")))
                .isFalse();
        assertThat(project.covers(json.readTree("{\"project_id\":\"7001\"}"))).isFalse();
        assertThat(project.covers(json.readTree("{\"group_id\":42}"))).isFalse();
        assertThat(ROUTE.covers(json.readTree("{\"group_id\":42}"))).isTrue();
    }

    @Test
    void shouldRejectTokenOfAnotherConnectionWhenReplayedToItsEndpoint() {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(KEY, null);
        GitLabWebhookSecretToken.Issued issued = gitLabWebhookSecretToken.issue(ROUTE);

        assertThat(gitLabWebhookSecretToken.verify(issued.token(), 8L, issued.keyId(), issued.routeId()))
                .isEmpty();
    }

    @Test
    void shouldAcceptPreviousKeyOnlyUnderItsOwnKeyId() {
        GitLabWebhookSecretToken.Issued old = credential(KEY, null).issue(ROUTE);

        GitLabWebhookSecretToken rotating = credential(NEXT_KEY, KEY);
        GitLabWebhookSecretToken.Issued next = rotating.issue(ROUTE);
        assertThat(next.keyId()).isNotEqualTo(old.keyId());
        assertThat(rotating.isAccepted(next.keyId())).isTrue();
        assertThat(rotating.isAccepted(old.keyId())).isTrue();
        assertThat(rotating.verify(old.token(), 7L, old.keyId(), old.routeId())).contains(ROUTE);
        assertThat(rotating.verify(old.token(), 7L, next.keyId(), old.routeId()))
                .isEmpty();
        assertThat(rotating.verify(old.token(), 7L, old.keyId(), next.routeId()))
                .isEmpty();

        GitLabWebhookSecretToken retired = credential(NEXT_KEY, null);
        assertThat(retired.isAccepted(old.keyId())).isFalse();
        assertThat(retired.verify(old.token(), 7L, old.keyId(), old.routeId())).isEmpty();
    }

    @Test
    void shouldRejectTokensThatAreNotExactlyTheSignedRoute() throws Exception {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(KEY, null);
        GitLabWebhookSecretToken.Issued issued = gitLabWebhookSecretToken.issue(ROUTE);
        String keyId = issued.keyId();
        String routeId = issued.routeId();

        assertThat(gitLabWebhookSecretToken.verify(null, 7L, keyId, routeId)).isEmpty();
        assertThat(gitLabWebhookSecretToken.verify(
                        "x".repeat(GitLabWebhookSecretToken.MAX_TOKEN_LENGTH + 1), 7L, keyId, routeId))
                .isEmpty();
        assertThat(gitLabWebhookSecretToken.verify(issued.token(), 7L, "unknown-key", routeId))
                .isEmpty();
        assertThat(gitLabWebhookSecretToken.verify(
                        credential(NEXT_KEY, null).issue(ROUTE).token(), 7L, keyId, routeId))
                .isEmpty();
        assertThat(gitLabWebhookSecretToken.verify(new PlainJWT(claims(b -> {})).serialize(), 7L, keyId, routeId))
                .isEmpty();

        // The exact header: algorithm, type and key id, nothing else.
        assertRejected(gitLabWebhookSecretToken, sign(JWSAlgorithm.HS512, keyId, h -> h, claims(b -> {})));
        assertRejected(
                gitLabWebhookSecretToken,
                sign(JWSAlgorithm.HS256, keyId, h -> h.type(JOSEObjectType.JWT), claims(b -> {})));
        assertRejected(
                gitLabWebhookSecretToken,
                sign(
                        JWSAlgorithm.HS256,
                        keyId,
                        h -> h.criticalParams(Set.of("x")).customParam("x", 1),
                        claims(b -> {})));
        assertRejected(
                gitLabWebhookSecretToken,
                sign(JWSAlgorithm.HS256, keyId, h -> h.customParam("x", "y"), claims(b -> {})));

        // Issuer, audience and the exact claim set.
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.issuer("other"))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.audience("other"))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("admin", true))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gid", null))));

        // A credential that also names the path of the group is of an earlier form.
        assertRejected(
                gitLabWebhookSecretToken,
                sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gpath", GROUP_PATH))));

        // A credential from before registrations had an identity proves none.
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("reg", null))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("hook", null))));
        assertRejected(
                gitLabWebhookSecretToken,
                sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("reg", "1-1-1-1-1"))));
        assertRejected(
                gitLabWebhookSecretToken,
                sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("reg", "other"))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("pid", "7001"))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("pid", 0L))));

        // Ids are positive integers, never strings, fractions, overflowing or signed values.
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("wid", "3"))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("wid", 3.5))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gid", 1e30))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gid", -42L))));
        assertRejected(gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.subject("07"))));
        assertRejected(
                gitLabWebhookSecretToken, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.subject("7.0"))));
        assertRejected(
                gitLabWebhookSecretToken,
                sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.subject("9223372036854775808"))));

        // The origin exactly as normalized.
        assertRejected(
                gitLabWebhookSecretToken,
                sign(
                        JWSAlgorithm.HS256,
                        keyId,
                        h -> h,
                        claims(b -> b.claim("origin", "HTTPS://Gitlab.fixture.invalid/"))));

        // Correctly signed and shaped, the token still verifies.
        assertThat(gitLabWebhookSecretToken.verify(
                        sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> {})), 7L, keyId, routeId))
                .contains(ROUTE);
    }

    @Test
    void shouldNameTheHookOfAReleaseCandidateButAcceptNoDeliveryFromIt() throws Exception {
        GitLabWebhookSecretToken rotating = credential(NEXT_KEY, KEY);
        for (String key : List.of(KEY, NEXT_KEY)) {
            String[] named = releaseCandidateRoute(key, ROUTE, GROUP_PATH).split("/", -1);

            assertThat(rotating.namesReleaseCandidateHook(named[0], named[1], ROUTE, GROUP_PATH))
                    .isTrue();
            for (var other : List.of(route(8L, 3L, 42L), route(7L, 4L, 42L), route(7L, 3L, 43L))) {
                assertThat(rotating.namesReleaseCandidateHook(named[0], named[1], other, GROUP_PATH))
                        .isFalse();
            }
            assertThat(rotating.namesReleaseCandidateHook(named[0], named[1], ROUTE, "course.fixture.invalid/other"))
                    .isFalse();
            assertThat(rotating.names(named[0], named[1], ROUTE)).isFalse();
        }

        // The token of a release candidate, at the URL that it was registered with.
        String[] named = releaseCandidateRoute(KEY, ROUTE, GROUP_PATH).split("/", -1);
        String token = sign(
                JWSAlgorithm.HS256,
                named[0],
                h -> h,
                claims(b -> b.claim("gpath", GROUP_PATH).claim("reg", null).claim("hook", null)));
        assertThat(rotating.verify(token, 7L, named[0], named[1])).isEmpty();
        assertThat(rotating.isOfEarlierVersion(token, 7L, named[0])).isTrue();
        assertThat(rotating.isOfEarlierVersion(token, 8L, named[0]))
                .as("another connection")
                .isFalse();
        assertThat(rotating.isOfEarlierVersion(token + "x", 7L, named[0]))
                .as("another signature")
                .isFalse();
        assertThat(rotating.isOfEarlierVersion(null, 7L, named[0])).isFalse();
        assertThat(new GitLabWebhookSignatureVerifier(rotating, new GitLabSubjectKeyDeriver())
                        .verify(new WebhookSignatureVerifier.WebhookRequest(
                                "/connections/7/" + named[0] + "/" + named[1],
                                null,
                                new byte[0],
                                Map.of("X-Gitlab-Token", token))))
                .isInstanceOf(WebhookSignatureVerifier.VerificationResult.EarlierVersion.class);
        assertThat(credential(NEXT_KEY, null).isOfEarlierVersion(token, 7L, named[0]))
                .as("a retired key: the operator has to act")
                .isFalse();
        assertThat(credential(NEXT_KEY, null).namesReleaseCandidateHook(named[0], named[1], ROUTE, GROUP_PATH))
                .as("a retired key")
                .isFalse();
        GitLabWebhookSecretToken.Issued current = rotating.issue(ROUTE);
        assertThat(rotating.namesReleaseCandidateHook(current.keyId(), current.routeId(), ROUTE, GROUP_PATH))
                .as("a webhook with its own identity")
                .isFalse();
        assertThat(rotating.isOfEarlierVersion(current.token(), 7L, current.keyId()))
                .as("the token of a webhook with its own identity")
                .isFalse();
    }

    /** The key, the route and the claims that 1.0.0-rc.31 made for this webhook. GitLab still has such webhooks. */
    @Test
    void shouldRecognizeTheWebhookThatTheLastReleaseCandidateRegistered() throws Exception {
        GitLabWebhookSecretToken token = credential(KEY, null);
        String keyId = "cPrbPNh8IyzuxNgN";
        String routeId = "pgxgHjMyAaEBRzRtsGVf9i";

        assertThat(token.namesReleaseCandidateHook(keyId, routeId, ROUTE, GROUP_PATH))
                .isTrue();
        assertThat(token.names(keyId, routeId, ROUTE)).isFalse();
        assertThat(token.isOfEarlierVersion(
                        sign(
                                JWSAlgorithm.HS256,
                                keyId,
                                h -> h,
                                claims(b -> b.claim("gpath", GROUP_PATH)
                                        .claim("reg", null)
                                        .claim("hook", null))),
                        7L,
                        keyId))
                .isTrue();
    }

    /** {@code {keyId}/{routeId}} as a 1.0 release candidate built it: a MAC over the owner of the webhook only. */
    static String releaseCandidateRoute(String secret, GitLabWebhookRoute route, String groupPath) {
        RoutingKeys.Key key = new RoutingKeys(new WebhookRoutingProperties(secret, null), "hephaestus-gitlab-route-key")
                .current()
                .orElseThrow();
        String owner = route.connectionId() + "\n" + route.workspaceId() + "\n" + route.providerOrigin() + "\n"
                + route.groupId() + "\n" + groupPath;
        return key.id() + "/" + key.mac("hephaestus-gitlab-route-id\n" + owner).substring(0, 22);
    }

    @Test
    void shouldRefuseToIssueWhatItWouldNotVerify() {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(KEY, null);

        // A zero id in any position is no route.
        for (var zero : List.of(route(0L, 3L, 42L), route(7L, 0L, 42L), route(7L, 3L, 0L))) {
            assertThatThrownBy(() -> gitLabWebhookSecretToken.issue(zero)).isInstanceOf(IllegalArgumentException.class);
        }
        // An operator can set a server address that makes the token too long to verify.
        var longest = new GitLabWebhookRoute(
                7L, 3L, "https://" + "g".repeat(2048) + ".invalid", 42L, REGISTRATION, HOOK, null);
        assertThatThrownBy(() -> gitLabWebhookSecretToken.issue(longest))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too long");
    }

    @Test
    void shouldIssueAndVerifyTheSmallestIds() {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(KEY, null);

        var smallest = route(1L, 1L, 1L);
        GitLabWebhookSecretToken.Issued issued = gitLabWebhookSecretToken.issue(smallest);
        assertThat(gitLabWebhookSecretToken.verify(issued.token(), 1L, issued.keyId(), issued.routeId()))
                .contains(smallest);
    }

    @Test
    void shouldIssueNothingWithoutRoutingKey() {
        GitLabWebhookSecretToken gitLabWebhookSecretToken = credential(null, null);

        assertThat(gitLabWebhookSecretToken.isConfigured()).isFalse();
        assertThatThrownBy(() -> gitLabWebhookSecretToken.issue(ROUTE)).isInstanceOf(IllegalStateException.class);
    }

    private void assertRejected(GitLabWebhookSecretToken gitLabWebhookSecretToken, String token) {
        GitLabWebhookSecretToken.Issued issued = gitLabWebhookSecretToken.issue(ROUTE);
        assertThat(gitLabWebhookSecretToken.verify(token, 7L, issued.keyId(), issued.routeId()))
                .isEmpty();
    }

    private static JWTClaimsSet claims(Consumer<JWTClaimsSet.Builder> change) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(GitLabWebhookSecretToken.ISSUER)
                .audience(GitLabWebhookSecretToken.AUDIENCE)
                .subject("7")
                .claim("wid", 3L)
                .claim("origin", ORIGIN)
                .claim("gid", 42L)
                .claim("reg", REGISTRATION.toString())
                .claim("hook", HOOK.toString());
        change.accept(builder);
        return builder.build();
    }

    /** A token signed with the configured key, but with a header and claims the test shapes. */
    private static String sign(
            JWSAlgorithm algorithm, String keyId, UnaryOperator<JWSHeader.Builder> header, JWTClaimsSet claims)
            throws Exception {
        JWSHeader.Builder builder = new JWSHeader.Builder(algorithm)
                .type(GitLabWebhookSecretToken.TYPE)
                .keyID(keyId);
        SignedJWT jwt = new SignedJWT(header.apply(builder).build(), claims);
        jwt.sign(new MACSigner(KEY.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
