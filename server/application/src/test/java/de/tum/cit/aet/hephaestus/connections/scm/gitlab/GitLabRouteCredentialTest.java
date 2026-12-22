package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import de.tum.cit.aet.hephaestus.connections.webhook.RoutingKeys;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class GitLabRouteCredentialTest {

    private static final String KEY = "routing-key-for-tests-0123456789abcdef-long-enough-for-hs512-signing";
    private static final String NEXT_KEY = "next-routing-key-for-tests-0123456789ab";
    private static final String ORIGIN = "https://gitlab.fixture.invalid";
    private static final UUID REGISTRATION = UUID.fromString("0a4f3c1e-7f5e-4a57-9d43-0f1d2c3b4a59");
    private static final UUID HOOK = UUID.fromString("5b1c9e2d-3a68-4f0b-8c7d-6e5f4a3b2c1d");
    private static final GitLabRouteCredential.Route ROUTE = route(7L, 3L, 42L, "course.fixture.invalid/workshop");

    private static GitLabRouteCredential.Route route(
            long connectionId, long workspaceId, long groupId, String groupPath) {
        return new GitLabRouteCredential.Route(
                connectionId, workspaceId, ORIGIN, groupId, groupPath, REGISTRATION, HOOK, null);
    }

    private static GitLabRouteCredential.Route route(UUID registration, UUID hook, @Nullable Long projectId) {
        return new GitLabRouteCredential.Route(
                7L, 3L, ORIGIN, 42L, "course.fixture.invalid/workshop", registration, hook, projectId);
    }

    private static GitLabRouteCredential credential(@Nullable String secret, @Nullable String previous) {
        return new GitLabRouteCredential(
                WebhookPropertiesFixture.withRouting(new WebhookProperties.Routing(secret, previous)));
    }

    @Test
    void shouldVerifyTheRouteItIssuedWhenConnectionKeyAndRouteMatch() {
        GitLabRouteCredential credential = credential(KEY, null);
        assertThat(credential.isConfigured()).isTrue();

        GitLabRouteCredential.Issued issued = credential.issue(ROUTE);

        assertThat(credential.verify(issued.token(), 7L, issued.keyId(), issued.routeId()))
                .contains(ROUTE);
        assertThat(credential.issue(ROUTE)).isEqualTo(issued);
        assertThat(issued.token().length()).isLessThanOrEqualTo(GitLabRouteCredential.MAX_TOKEN_LENGTH);
        assertThat(issued.toString()).doesNotContain(issued.token());
    }

    @Test
    void shouldNameEveryChangedRouteClaimWithAnotherRouteIdUnderTheSameKey() {
        GitLabRouteCredential credential = credential(KEY, null);
        GitLabRouteCredential.Issued issued = credential.issue(ROUTE);

        for (var changed : List.of(
                route(7L, 3L, 42L, "course.fixture.invalid/workshop-previous"),
                route(UUID.randomUUID(), HOOK, null),
                route(REGISTRATION, UUID.randomUUID(), null),
                route(REGISTRATION, HOOK, 7001L))) {
            GitLabRouteCredential.Issued other = credential.issue(changed);

            assertThat(other.keyId()).isEqualTo(issued.keyId());
            assertThat(other.routeId()).isNotEqualTo(issued.routeId());
            assertThat(credential.verify(other.token(), 7L, other.keyId(), other.routeId()))
                    .contains(changed);
            assertThat(credential.verify(issued.token(), 7L, issued.keyId(), other.routeId()))
                    .isEmpty();
            assertThat(credential.verify(other.token(), 7L, other.keyId(), issued.routeId()))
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
        GitLabRouteCredential credential = credential(KEY, null);
        GitLabRouteCredential.Issued issued = credential.issue(ROUTE);

        assertThat(credential.verify(issued.token(), 8L, issued.keyId(), issued.routeId()))
                .isEmpty();
    }

    @Test
    void shouldAcceptPreviousKeyOnlyUnderItsOwnKeyId() {
        GitLabRouteCredential.Issued old = credential(KEY, null).issue(ROUTE);

        GitLabRouteCredential rotating = credential(NEXT_KEY, KEY);
        GitLabRouteCredential.Issued next = rotating.issue(ROUTE);
        assertThat(next.keyId()).isNotEqualTo(old.keyId());
        assertThat(rotating.isAccepted(next.keyId())).isTrue();
        assertThat(rotating.isAccepted(old.keyId())).isTrue();
        assertThat(rotating.verify(old.token(), 7L, old.keyId(), old.routeId())).contains(ROUTE);
        assertThat(rotating.verify(old.token(), 7L, next.keyId(), old.routeId()))
                .isEmpty();
        assertThat(rotating.verify(old.token(), 7L, old.keyId(), next.routeId()))
                .isEmpty();

        GitLabRouteCredential retired = credential(NEXT_KEY, null);
        assertThat(retired.isAccepted(old.keyId())).isFalse();
        assertThat(retired.verify(old.token(), 7L, old.keyId(), old.routeId())).isEmpty();
    }

    @Test
    void shouldRejectTokensThatAreNotExactlyTheSignedRoute() throws Exception {
        GitLabRouteCredential credential = credential(KEY, null);
        GitLabRouteCredential.Issued issued = credential.issue(ROUTE);
        String keyId = issued.keyId();
        String routeId = issued.routeId();

        assertThat(credential.verify(null, 7L, keyId, routeId)).isEmpty();
        assertThat(credential.verify("x".repeat(GitLabRouteCredential.MAX_TOKEN_LENGTH + 1), 7L, keyId, routeId))
                .isEmpty();
        assertThat(credential.verify(issued.token(), 7L, "unknown-key", routeId))
                .isEmpty();
        assertThat(credential.verify(credential(NEXT_KEY, null).issue(ROUTE).token(), 7L, keyId, routeId))
                .isEmpty();
        assertThat(credential.verify(new PlainJWT(claims(b -> {})).serialize(), 7L, keyId, routeId))
                .isEmpty();

        // The exact header: algorithm, type and key id, nothing else.
        assertRejected(credential, sign(JWSAlgorithm.HS512, keyId, h -> h, claims(b -> {})));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h.type(JOSEObjectType.JWT), claims(b -> {})));
        assertRejected(
                credential,
                sign(
                        JWSAlgorithm.HS256,
                        keyId,
                        h -> h.criticalParams(Set.of("x")).customParam("x", 1),
                        claims(b -> {})));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h.customParam("x", "y"), claims(b -> {})));

        // Issuer, audience and the exact claim set.
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.issuer("other"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.audience("other"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("admin", true))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gid", null))));

        // A credential from before registrations had an identity proves none.
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("reg", null))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("hook", null))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("reg", "1-1-1-1-1"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("reg", "other"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("pid", "7001"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("pid", 0L))));

        // Ids are positive integers, never strings, fractions, overflowing or signed values.
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("wid", "3"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("wid", 3.5))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gid", 1e30))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.claim("gid", -42L))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.subject("07"))));
        assertRejected(credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.subject("7.0"))));
        assertRejected(
                credential, sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> b.subject("9223372036854775808"))));

        // The origin exactly as normalized.
        assertRejected(
                credential,
                sign(
                        JWSAlgorithm.HS256,
                        keyId,
                        h -> h,
                        claims(b -> b.claim("origin", "HTTPS://Gitlab.fixture.invalid/"))));

        // Correctly signed and shaped, the token still verifies.
        assertThat(credential.verify(sign(JWSAlgorithm.HS256, keyId, h -> h, claims(b -> {})), 7L, keyId, routeId))
                .contains(ROUTE);
    }

    @Test
    void shouldNameTheHookOfAReleaseCandidateButAcceptNoDeliveryFromIt() throws Exception {
        GitLabRouteCredential rotating = credential(NEXT_KEY, KEY);
        for (String key : List.of(KEY, NEXT_KEY)) {
            String[] named = releaseCandidateRoute(key, ROUTE).split("/", -1);

            assertThat(rotating.namesReleaseCandidateHook(named[0], named[1], ROUTE))
                    .isTrue();
            for (var other : List.of(
                    route(8L, 3L, 42L, ROUTE.groupPath()),
                    route(7L, 4L, 42L, ROUTE.groupPath()),
                    route(7L, 3L, 43L, ROUTE.groupPath()),
                    route(7L, 3L, 42L, "course.fixture.invalid/other"))) {
                assertThat(rotating.namesReleaseCandidateHook(named[0], named[1], other))
                        .isFalse();
            }
            assertThat(rotating.names(named[0], named[1], ROUTE)).isFalse();
        }

        // The token of a release candidate, at the URL that it was registered with.
        String[] named = releaseCandidateRoute(KEY, ROUTE).split("/", -1);
        String token = sign(
                JWSAlgorithm.HS256,
                named[0],
                h -> h,
                claims(b -> b.claim("reg", null).claim("hook", null)));
        assertThat(rotating.verify(token, 7L, named[0], named[1])).isEmpty();
        assertThat(credential(NEXT_KEY, null).namesReleaseCandidateHook(named[0], named[1], ROUTE))
                .as("a retired key")
                .isFalse();
        GitLabRouteCredential.Issued current = rotating.issue(ROUTE);
        assertThat(rotating.namesReleaseCandidateHook(current.keyId(), current.routeId(), ROUTE))
                .as("a hook with its own identity")
                .isFalse();
    }

    /** {@code {keyId}/{routeId}} as a 1.0 release candidate built it: a MAC over the owner of the hook only. */
    static String releaseCandidateRoute(String secret, GitLabRouteCredential.Route route) {
        RoutingKeys.Key key = new RoutingKeys(
                        new WebhookProperties.Routing(secret, null), "hephaestus-gitlab-route-key")
                .current()
                .orElseThrow();
        String owner = route.connectionId() + "\n" + route.workspaceId() + "\n" + route.providerOrigin() + "\n"
                + route.groupId() + "\n" + route.groupPath();
        return key.id() + "/" + key.mac("hephaestus-gitlab-route-id\n" + owner).substring(0, 22);
    }

    @Test
    void shouldRefuseToIssueWhatItWouldNotVerify() {
        GitLabRouteCredential credential = credential(KEY, null);

        assertThatThrownBy(() -> credential.issue(route(7L, 3L, 42L, "g".repeat(513))))
                .isInstanceOf(IllegalArgumentException.class);
        // A zero id in any position is no route.
        for (var zero : List.of(route(0L, 3L, 42L, "group"), route(7L, 0L, 42L, "group"), route(7L, 3L, 0L, "group"))) {
            assertThatThrownBy(() -> credential.issue(zero)).isInstanceOf(IllegalArgumentException.class);
        }
        // A group path within its 512 characters can still make a token too long to verify: each character of a
        // non-ASCII path takes several bytes once encoded.
        assertThatThrownBy(() -> credential.issue(route(7L, 3L, 42L, "中".repeat(512))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too long");
    }

    @Test
    void shouldIssueAndVerifyTheSmallestIdsAndTheLongestGroupPath() {
        GitLabRouteCredential credential = credential(KEY, null);

        var smallest = route(1L, 1L, 1L, "g");
        GitLabRouteCredential.Issued issued = credential.issue(smallest);
        assertThat(credential.verify(issued.token(), 1L, issued.keyId(), issued.routeId()))
                .contains(smallest);
        var longest = route(7L, 3L, 42L, "g".repeat(512));
        GitLabRouteCredential.Issued longIssued = credential.issue(longest);
        assertThat(credential.verify(longIssued.token(), 7L, longIssued.keyId(), longIssued.routeId()))
                .contains(longest);
    }

    @Test
    void shouldIssueNothingWithoutRoutingKey() {
        GitLabRouteCredential credential = credential(null, null);

        assertThat(credential.isConfigured()).isFalse();
        assertThatThrownBy(() -> credential.issue(ROUTE)).isInstanceOf(IllegalStateException.class);
    }

    private void assertRejected(GitLabRouteCredential credential, String token) {
        GitLabRouteCredential.Issued issued = credential.issue(ROUTE);
        assertThat(credential.verify(token, 7L, issued.keyId(), issued.routeId()))
                .isEmpty();
    }

    private static JWTClaimsSet claims(Consumer<JWTClaimsSet.Builder> change) {
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .issuer(GitLabRouteCredential.ISSUER)
                .audience(GitLabRouteCredential.AUDIENCE)
                .subject("7")
                .claim("wid", 3L)
                .claim("origin", ORIGIN)
                .claim("gid", 42L)
                .claim("gpath", "course.fixture.invalid/workshop")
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
                .type(GitLabRouteCredential.TYPE)
                .keyID(keyId);
        SignedJWT jwt = new SignedJWT(header.apply(builder).build(), claims);
        jwt.sign(new MACSigner(KEY.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
