package de.tum.cit.aet.hephaestus.connections.provider.github.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests pinning the GitHub HMAC-SHA256 verifier to the canonical
 * {@code sha256=<hex>} layout the GitHub Apps platform sends. The HMAC routine itself
 * mirrors {@code connections.webhook.github.HmacVerifier} bit-for-bit; these tests
 * guard that the SPI-side adapter doesn't drift from it.
 */
class GitHubWebhookSignatureVerifierTest extends BaseUnitTest {

    private static final String SECRET = "github-app-shared-secret-32-bytes-long-XYZ";
    private static final String PREVIOUS = "github-app-previous-secret-32-bytes-long-ABC";
    private static final Instant UNTIL = Instant.parse("2027-01-10T12:00:00Z");

    @Test
    void validSignatureVerified() {
        byte[] body = body("{\"action\":\"opened\"}");
        String sig = "sha256=" + hmacHex(SECRET, body);
        VerificationResult result = newVerifier(SECRET).verify(req(body, header("X-Hub-Signature-256", sig)));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void shouldVerifyBothSecretsWhenThePreviousOneIsSet() {
        byte[] body = body("{\"action\":\"opened\"}");
        GitHubWebhookSignatureVerifier verifier = newVerifier(SECRET, PREVIOUS);

        assertThat(verifier.verify(signed(SECRET, body))).isInstanceOf(VerificationResult.Verified.class);
        assertThat(verifier.verify(signed(PREVIOUS, body))).isInstanceOf(VerificationResult.Verified.class);
        assertThat(verifier.verify(signed("another-secret", body)))
                .isEqualTo(new VerificationResult.Invalid("signature-mismatch"));
    }

    @Test
    void shouldRefuseThePreviousSecretWhenItsEndTimePassesWithoutARestart() {
        byte[] body = body("{}");
        ControlledClock clock = new ControlledClock(UNTIL.minusSeconds(1));
        GitHubWebhookSignatureVerifier verifier = newVerifier(SECRET, PREVIOUS, clock);
        assertThat(verifier.verify(signed(PREVIOUS, body))).isInstanceOf(VerificationResult.Verified.class);

        clock.set(UNTIL);

        assertThat(verifier.verify(signed(PREVIOUS, body)))
                .isEqualTo(new VerificationResult.Invalid("signature-mismatch"));
        assertThat(verifier.verify(signed(SECRET, body))).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void shouldRefuseThePreviousSecretWhenItIsRemoved() {
        byte[] body = body("{}");

        assertThat(newVerifier(SECRET).verify(signed(PREVIOUS, body)))
                .isEqualTo(new VerificationResult.Invalid("signature-mismatch"));
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "\t"})
    void shouldVerifyNothingWithTheSecretWhenItIsBlank(String blank) {
        byte[] body = body("{}");

        assertThat(newVerifier(SECRET, blank).verify(signed(blank, body)))
                .isEqualTo(new VerificationResult.Invalid("signature-mismatch"));
        assertThat(newVerifier(null, blank).verify(signed(blank, body)))
                .isEqualTo(new VerificationResult.Invalid("missing-secret"));
    }

    @Test
    void tamperedBodyInvalid() {
        byte[] signedBody = body("{\"action\":\"opened\"}");
        String sig = "sha256=" + hmacHex(SECRET, signedBody);
        byte[] tampered = body("{\"action\":\"OPENED\"}");

        VerificationResult result = newVerifier(SECRET).verify(req(tampered, header("X-Hub-Signature-256", sig)));

        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
        assertThat(((VerificationResult.Invalid) result).reason()).isEqualTo("signature-mismatch");
    }

    @Test
    void wrongAlgorithmPrefixInvalid() {
        // SHA-1 path (legacy X-Hub-Signature) must NOT be accepted via the new header name.
        byte[] body = body("{}");
        VerificationResult result =
                newVerifier(SECRET).verify(req(body, header("X-Hub-Signature-256", "sha1=deadbeef")));

        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
        assertThat(((VerificationResult.Invalid) result).reason()).isEqualTo("unsupported-signature-algo");
    }

    @ParameterizedTest
    @ValueSource(strings = {"sha256", "sha256=", "sha256=zz", "sha256=\u0000", "sha256=\ud800", "=", "sha256=sha256="})
    void shouldRefuseTheSignatureWhenItIsMalformed(String malformed) {
        assertThat(newVerifier(SECRET).verify(req(body("{}"), header("X-Hub-Signature-256", malformed))))
                .isInstanceOf(VerificationResult.Invalid.class);
    }

    @Test
    void shouldFailRatherThanRefuseTheSignatureWhenTheHmacIsUnavailable() {
        WebhookRequest request = signed(SECRET, body("{}"));
        GitHubWebhookSignatureVerifier verifier = newVerifier(SECRET);

        try (var mac = mockStatic(Mac.class)) {
            mac.when(() -> Mac.getInstance("HmacSHA256")).thenThrow(new NoSuchAlgorithmException("no provider"));

            assertThatThrownBy(() -> verifier.verify(request))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("HmacSHA256 unavailable");
        }
    }

    @Test
    void missingSignatureHeaderIsMissingSignature() {
        VerificationResult result = newVerifier(SECRET).verify(req(body("{}")));

        assertThat(result).isInstanceOf(VerificationResult.MissingSignature.class);
    }

    @Test
    void unconfiguredSecretSurfacesAsInvalid() {
        byte[] body = body("{}");
        String sig = "sha256=" + hmacHex(SECRET, body);

        VerificationResult result = newVerifier(null).verify(req(body, header("X-Hub-Signature-256", sig)));

        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
        assertThat(((VerificationResult.Invalid) result).reason()).isEqualTo("missing-secret");
    }

    @Test
    void blankSignatureHeaderTreatedAsMissing() {
        VerificationResult result = newVerifier(SECRET).verify(req(body("{}"), header("X-Hub-Signature-256", "   ")));

        assertThat(result).isInstanceOf(VerificationResult.MissingSignature.class);
    }

    @Test
    void headerLookupIsCaseInsensitive() {
        byte[] body = body("{}");
        String sig = "sha256=" + hmacHex(SECRET, body);

        VerificationResult result = newVerifier(SECRET).verify(req(body, header("x-hub-signature-256", sig)));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void verifierIdentifiesAsGithubKind() {
        assertThat(newVerifier(SECRET).kind()).isEqualTo(IntegrationKind.GITHUB);
    }

    @Test
    void pingEventShortCircuitsBeforeSignatureCheck() {
        // GitHub posts a setup-time ping with no signature; the verifier must respond
        // 200 OK before the HMAC step (so the App installation registration succeeds).
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-GitHub-Event", "ping");
        headers.put("X-GitHub-Delivery", "delivery-id");

        VerificationResult result = newVerifier(SECRET).verify(new WebhookRequest("", null, body("{}"), headers));

        assertThat(result).isInstanceOf(VerificationResult.RespondImmediately.class);
        VerificationResult.RespondImmediately respond = (VerificationResult.RespondImmediately) result;
        assertThat(respond.statusCode()).isEqualTo(200);
        assertThat(new String(respond.body(), StandardCharsets.UTF_8)).contains("pong");
    }

    /** GitHub delivers to one address. Not even its ping gets an answer at another one. */
    @ParameterizedTest
    @ValueSource(strings = {"/", "/other", "/connections/1/key/route"})
    void shouldRefuseEachAddressBelowItsOwn(String path) {
        byte[] body = body("{}");
        var signed = signed(SECRET, body);

        assertThat(newVerifier(SECRET).verify(new WebhookRequest(path, null, body, signed.headers())))
                .isEqualTo(new VerificationResult.Invalid("unknown-address"));
        assertThat(newVerifier(SECRET).verify(new WebhookRequest(path, null, body, Map.of("X-GitHub-Event", "ping"))))
                .isEqualTo(new VerificationResult.Invalid("unknown-address"));
    }

    // Helpers

    private static GitHubWebhookSignatureVerifier newVerifier(@Nullable String secret) {
        return newVerifier(secret, null);
    }

    private static GitHubWebhookSignatureVerifier newVerifier(@Nullable String secret, @Nullable String previous) {
        return newVerifier(secret, previous, new ControlledClock(UNTIL.minusSeconds(1)));
    }

    private static GitHubWebhookSignatureVerifier newVerifier(
            @Nullable String secret, @Nullable String previous, Clock clock) {
        return new GitHubWebhookSignatureVerifier(
                new GitHubWebhookSecretSource(props(secret, previous), clock), new GitHubSubjectKeyDeriver());
    }

    /** Builds a fully-populated WebhookProperties (record requires all components). */
    private static WebhookProperties props(@Nullable String secret, @Nullable String previous) {
        return new WebhookProperties(
                secret,
                previous,
                UNTIL.toString(),
                new WebhookProperties.TokenRotation(7, 90),
                new WebhookProperties.Http(26_214_400L),
                new WebhookProperties.Routing(null, null));
    }

    private static String hmacHex(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static WebhookRequest signed(String secret, byte[] body) {
        return req(body, header("X-Hub-Signature-256", "sha256=" + hmacHex(secret, body)));
    }

    private static byte[] body(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static Map.Entry<String, String> header(String name, String value) {
        return Map.entry(name, value);
    }

    @SafeVarargs
    private static WebhookRequest req(byte[] body, Map.Entry<String, String>... headers) {
        Map<String, String> map = new LinkedHashMap<>();
        for (var h : headers) {
            map.put(h.getKey(), h.getValue());
        }
        return new WebhookRequest("", null, body, map);
    }
}
