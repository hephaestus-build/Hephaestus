package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;

import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackRequestSignatures;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SlackSignatureVerifierTest extends BaseUnitTest {

    private static final String SECRET = "8f742231b10e4f81b3e2c9a7d6541abc";
    private static final String PREVIOUS = "1c9e02d4a7b85f36e0d1c2b3a4958677";
    private static final long NOW = 1_700_000_000L;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
    private static final Instant UNTIL = Instant.ofEpochSecond(NOW + 100);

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

    @Test
    @DisplayName("during a rotation, requests signed with the current and with the previous secret verify")
    void bothSecretsVerifyDuringARotation() {
        byte[] body = body("{}");
        String ts = Long.toString(NOW);
        SlackSignatureVerifier verifier = rotating(PREVIOUS);

        assertThat(verifier.verify(ts, sign(SECRET, ts, body), body, NOW)).isTrue();
        assertThat(verifier.verify(ts, sign(PREVIOUS, ts, body), body, NOW)).isTrue();
        assertThat(verifier.verify(ts, sign("another-secret", ts, body), body, NOW))
                .isFalse();
    }

    @Test
    @DisplayName("the previous secret fails at its end time without a restart")
    void thePreviousSecretFailsAtItsEndTime() {
        byte[] body = body("{}");
        ControlledClock clock = new ControlledClock(UNTIL.minusSeconds(1));
        SlackSignatureVerifier verifier = new SlackSignatureVerifier(SECRET, PREVIOUS, UNTIL.toString(), clock);
        String before = Long.toString(clock.instant().getEpochSecond());
        assertThat(verifier.verify(
                        before,
                        sign(PREVIOUS, before, body),
                        body,
                        clock.instant().getEpochSecond()))
                .isTrue();

        clock.set(UNTIL);
        long end = UNTIL.getEpochSecond();
        String after = Long.toString(end);

        assertThat(verifier.verify(after, sign(PREVIOUS, after, body), body, end))
                .isFalse();
        assertThat(verifier.verify(after, sign(SECRET, after, body), body, end)).isTrue();
    }

    @Test
    @DisplayName("after the rotation, only the current secret verifies")
    void thePreviousSecretFailsOnceItIsRemoved() {
        byte[] body = body("{}");
        String ts = Long.toString(NOW);

        assertThat(newVerifier(SECRET).verify(ts, sign(PREVIOUS, ts, body), body, NOW))
                .isFalse();
    }

    @Test
    @DisplayName("the previous secret keeps the five-minute timestamp window")
    void thePreviousSecretKeepsTheTimestampWindow() {
        byte[] body = body("{}");
        String expired = Long.toString(NOW - 301);
        SlackSignatureVerifier verifier = rotating(PREVIOUS);

        assertThat(verifier.check(expired, sign(PREVIOUS, expired, body), body, NOW)
                        .status())
                .isEqualTo(SlackRequestSignatures.Verification.Status.STALE_TIMESTAMP);
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "\t"})
    @DisplayName("a blank previous secret verifies nothing")
    void aBlankPreviousSecretVerifiesNothing(String blank) {
        byte[] body = body("{}");
        String ts = Long.toString(NOW);

        assertThat(rotating(blank).verify(ts, sign(blank, ts, body), body, NOW)).isFalse();
    }

    @Test
    @DisplayName("the server reads an unset previous secret as none")
    void anUnsetPreviousSecretIsNone() {
        byte[] body = body("{}");
        String ts = Long.toString(NOW);
        slackEnabled()
                .withPropertyValues(
                        "hephaestus.integration.slack.signing-secret=" + SECRET,
                        "hephaestus.integration.slack.previous-signing-secret=")
                .run(context -> assertThat(context.getBean(SlackSignatureVerifier.class)
                                .verify(ts, sign(SECRET, ts, body), body, NOW))
                        .isTrue());
        slackEnabled()
                .withPropertyValues(
                        "hephaestus.integration.slack.signing-secret=" + SECRET,
                        "hephaestus.integration.slack.previous-signing-secret=" + PREVIOUS,
                        "hephaestus.integration.slack.previous-signing-secret-until=" + UNTIL)
                .run(context -> assertThat(context.getBean(SlackSignatureVerifier.class)
                                .verify(ts, sign(PREVIOUS, ts, body), body, NOW))
                        .isTrue());
    }

    @Test
    @DisplayName("a previous secret equal to the current one stops the start and names no value")
    void anUnchangedSecretFailsFast() {
        assertThatThrownBy(() -> rotating(SECRET))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PREVIOUS_SIGNING_SECRET must differ")
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void unconfiguredSecretFailsFast() {
        assertThatThrownBy(() -> newVerifier("   "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("signing-secret is blank");
    }

    private static ApplicationContextRunner slackEnabled() {
        return new ApplicationContextRunner()
                .withUserConfiguration(SlackSignatureVerifier.class)
                .withBean(Clock.class, () -> CLOCK)
                .withPropertyValues("hephaestus.integration.slack.enabled=true", RuntimeRole.SERVER_PROPERTY + "=true");
    }

    @Test
    @DisplayName("the server receives Slack and verifies it")
    void serverRoleCreatesTheVerifier() {
        slackEnabled()
                .withPropertyValues("hephaestus.integration.slack.signing-secret=" + SECRET)
                .run(context -> assertThat(context).hasSingleBean(SlackSignatureVerifier.class));
    }

    @Test
    @DisplayName("the server role refuses to boot with Slack enabled and no signing secret")
    void serverRoleWithoutSigningSecretFailsFast() {
        slackEnabled()
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("signing-secret is blank"));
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
        return new SlackSignatureVerifier(secret, "", "", CLOCK);
    }

    private static SlackSignatureVerifier rotating(String previous) {
        return new SlackSignatureVerifier(SECRET, previous, UNTIL.toString(), CLOCK);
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
