package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SlackSignatureVerifierTest extends BaseUnitTest {

    private static final String SECRET = "8f742231b10e4f81b3e2c9a7d6541abc";
    private static final long NOW = 1_700_000_000L;

    @Test
    void validSignatureWithinWindowVerifies() {
        byte[] body = body("token=abc&command=%2Fconversation");
        String ts = Long.toString(NOW);
        String sig = sign(SECRET, ts, body);

        assertThat(newVerifier(SECRET).verify(ts, sig, body, NOW)).isTrue();
    }

    @Test
    void timestampAtWindowEdgeAccepted() {
        byte[] body = body("{}");
        String ts = Long.toString(NOW - 300);
        String sig = sign(SECRET, ts, body);

        assertThat(newVerifier(SECRET).verify(ts, sig, body, NOW)).isTrue();
    }

    private static Stream<Arguments> rejectedSignatures() {
        byte[] signedBody = body("{\"text\":\"hello\"}");
        String validTs = Long.toString(NOW);
        String validSig = sign(SECRET, validTs, signedBody);
        byte[] tamperedBody = body("{\"text\":\"HELLO\"}");

        String expiredTs = Long.toString(NOW - 301);
        byte[] expiredBody = body("token=abc&command=%2Fconversation");
        String expiredSig = sign(SECRET, expiredTs, expiredBody);

        String nonNumericTs = "not-a-number";
        byte[] plainBody = body("{}");
        String nonNumericSig = sign(SECRET, nonNumericTs, plainBody);

        return Stream.of(
                Arguments.of("expired timestamp outside replay window", expiredTs, expiredSig, expiredBody),
                Arguments.of("tampered body", validTs, validSig, tamperedBody),
                Arguments.of("wrong signature", validTs, "v0=deadbeef", plainBody),
                Arguments.of("non-numeric timestamp", nonNumericTs, nonNumericSig, plainBody),
                Arguments.of("empty timestamp", "", validSig, signedBody),
                Arguments.of("blank timestamp", " ", validSig, signedBody),
                Arguments.of("timestamp above the range of a long", "9223372036854775808", validSig, signedBody),
                Arguments.of("lowest timestamp", Long.toString(Long.MIN_VALUE), validSig, signedBody),
                Arguments.of(
                        "timestamp whose drift overflows", Long.toString(NOW + Long.MIN_VALUE), validSig, signedBody),
                Arguments.of("empty signature", validTs, "", signedBody),
                Arguments.of("signature without a digest", validTs, "v0=", signedBody),
                Arguments.of("signature that is no text", validTs, "v0=\u0000\ud800", signedBody));
    }

    @ParameterizedTest(name = "{0} is rejected")
    @MethodSource("rejectedSignatures")
    void invalidSignatureRejected(String description, String ts, String sig, byte[] body) {
        assertThat(newVerifier(SECRET).verify(ts, sig, body, NOW)).isFalse();
    }

    @Test
    void shouldFailRatherThanRefuseTheSignatureWhenTheHmacIsUnavailable() {
        byte[] body = body("{}");
        String ts = Long.toString(NOW);
        String sig = sign(SECRET, ts, body);
        SlackSignatureVerifier verifier = newVerifier(SECRET);

        try (var mac = mockStatic(Mac.class)) {
            mac.when(() -> Mac.getInstance("HmacSHA256")).thenThrow(new NoSuchAlgorithmException("no provider"));

            assertThatThrownBy(() -> verifier.check(ts, sig, body, NOW))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("HmacSHA256 unavailable");
        }
    }

    @Test
    void nullTimestampOrSignatureRejected() {
        byte[] body = body("{}");
        String ts = Long.toString(NOW);
        String sig = sign(SECRET, ts, body);

        SlackSignatureVerifier verifier = newVerifier(SECRET);
        assertThat(verifier.verify(null, sig, body, NOW)).isFalse();
        assertThat(verifier.verify(ts, null, body, NOW)).isFalse();
        assertThat(verifier.verify(ts, sig, null, NOW)).isFalse();
    }

    private static SlackSignatureVerifier newVerifier(String secret) {
        return new SlackSignatureVerifier(secret);
    }

    private static String sign(String secret, String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
            return "v0=" + HexFormat.of().formatHex(mac.doFinal(rawBody));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static byte[] body(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
