package de.tum.cit.aet.hephaestus.connections.provider.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SlackEventsApiSignatureVerifierTest extends BaseUnitTest {

    private static final String SECRET = "test-signing-secret";

    private final SlackEventsApiSignatureVerifier verifier = new SlackEventsApiSignatureVerifier(
            new SlackSignatureVerifier(SECRET, "", "", Clock.systemUTC()),
            JsonMapper.builder().build(),
            new SlackSubjectKeyDeriver());

    @Test
    void urlVerificationRespondsWithPlainChallenge() {
        byte[] body = "{\"type\":\"url_verification\",\"challenge\":\"abc123\"}".getBytes(StandardCharsets.UTF_8);

        VerificationResult result = verifier.verify(new WebhookRequest(
                "", null, body, signedHeaders(body, Instant.now().getEpochSecond())));

        assertThat(result).isInstanceOf(VerificationResult.RespondImmediately.class);
        VerificationResult.RespondImmediately response = (VerificationResult.RespondImmediately) result;
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.contentType()).isEqualTo("text/plain; charset=utf-8");
        assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("abc123");
    }

    @Test
    void validEventCallbackIsVerified() {
        byte[] body = "{\"type\":\"event_callback\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"message\"}}"
                .getBytes(StandardCharsets.UTF_8);

        VerificationResult result = verifier.verify(new WebhookRequest(
                "", null, body, signedHeaders(body, Instant.now().getEpochSecond())));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void aSignedBodyThatIsNoJsonIsNotARefusedSignature() {
        byte[] body = "{not json".getBytes(StandardCharsets.UTF_8);

        VerificationResult result = verifier.verify(new WebhookRequest(
                "", null, body, signedHeaders(body, Instant.now().getEpochSecond())));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    /** HTTP header names have no case, and a proxy can send them in lower case. */
    @Test
    void shouldReadTheSignatureHeadersInAnyCase() {
        byte[] body = "{\"type\":\"event_callback\"}".getBytes(StandardCharsets.UTF_8);
        long now = Instant.now().getEpochSecond();

        VerificationResult result = verifier.verify(new WebhookRequest(
                "",
                null,
                body,
                Map.of("x-slack-request-timestamp", String.valueOf(now), "x-slack-signature", signature(body, now))));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void shouldReportAMissingSignatureWhenTheHeadersAreAbsent() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verify(new WebhookRequest("", null, body, Map.of("Content-Type", "application/json"))))
                .isInstanceOf(VerificationResult.MissingSignature.class);
    }

    @Test
    void invalidSignatureIsRejected() {
        byte[] body = "{\"type\":\"event_callback\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"message\"}}"
                .getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = Map.of(
                "X-Slack-Request-Timestamp",
                String.valueOf(Instant.now().getEpochSecond()),
                "X-Slack-Signature",
                "v0=deadbeef");

        VerificationResult result = verifier.verify(new WebhookRequest("", null, body, headers));

        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
    }

    @Test
    void expiredTimestampIsRejected() {
        byte[] body = "{\"type\":\"event_callback\",\"event_id\":\"Ev1\",\"event\":{\"type\":\"message\"}}"
                .getBytes(StandardCharsets.UTF_8);
        long expiredTimestamp = Instant.now().getEpochSecond() - 301;

        VerificationResult result =
                verifier.verify(new WebhookRequest("", null, body, signedHeaders(body, expiredTimestamp)));

        assertThat(result).isInstanceOf(VerificationResult.StaleTimestamp.class);
    }

    @Test
    void shouldRefuseASignedDeliveryBelowItsOwnAddress() {
        byte[] body = "{\"type\":\"url_verification\",\"challenge\":\"abc123\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verify(new WebhookRequest(
                        "/other", null, body, signedHeaders(body, Instant.now().getEpochSecond()))))
                .isEqualTo(new VerificationResult.Invalid("unknown-address"));
    }

    private static Map<String, String> signedHeaders(byte[] body, long timestamp) {
        return Map.of(
                "X-Slack-Request-Timestamp",
                String.valueOf(timestamp),
                "X-Slack-Signature",
                signature(body, timestamp));
    }

    private static String signature(byte[] body, long timestamp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
            return "v0=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
