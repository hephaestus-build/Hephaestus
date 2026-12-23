package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockStatic;

import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Subscription;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Outline verifier: a correct HMAC over {@code "<millis>." + body} keyed by the route's secret
 * verifies; a wrong signature, a replayed (stale-timestamp) delivery and a missing header each map to
 * the right {@link VerificationResult}. {@code t} is
 * epoch <em>milliseconds</em> against a seconds-based ±300s window.
 */
class OutlineWebhookSignatureVerifierTest extends BaseUnitTest {

    private static final OutlineWebhookSigningSecret CREDENTIAL =
            new OutlineWebhookSigningSecret(WebhookPropertiesFixture.withRouting(
                    new WebhookProperties.Routing("routing-key-for-outline-verifier-tests", null)));
    private static final OutlineWebhookSigningSecret.Issued ROUTE = CREDENTIAL.issue();
    private static final byte[] SECRET = ROUTE.signingSecret().getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-07-05T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final OutlineWebhookSignatureVerifier VERIFIER = new OutlineWebhookSignatureVerifier(
            CLOCK, CREDENTIAL, new OutlineSubjectKeyDeriver(JsonMapper.builder().build()));

    private static String sign(long timestampMillis, byte[] body, byte[] secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update((timestampMillis + ".").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static WebhookRequest request(@Nullable String signatureHeader, byte[] body) {
        Map<String, String> headers = signatureHeader == null ? Map.of() : Map.of("Outline-Signature", signatureHeader);
        return new WebhookRequest("/" + ROUTE.route(), null, body, headers);
    }

    @Test
    void shouldStoreAVerifiedDeliveryUnderTheRouteItProved() {
        byte[] body = "{\"id\":\"delivery-1\",\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\"}"
                .getBytes(StandardCharsets.UTF_8);
        long ts = NOW.toEpochMilli();
        var payload = JsonMapper.builder().build().readTree(body);

        assertThat(VERIFIER.verify(request("t=" + ts + ",s=" + sign(ts, body, SECRET), body)))
                .isInstanceOfSatisfying(VerificationResult.Verified.class, verified -> {
                    var event = verified.event().apply(payload);
                    assertThat(event.subject()).isEqualTo("outline.sub-1.documents~update");
                    assertThat(event.sender()).isEqualTo(new Subscription("sub-1", ROUTE.route()));
                    assertThat(verified.deliveryKey().get()).isEqualTo("outline-delivery-1");
                    assertThat(event.headers()).isEqualTo(Map.of(OutlineWebhookSigningSecret.ROUTE, ROUTE.route()));
                });
    }

    /** The secret of one route signs no delivery at another one, at an unknown key, or at the general address. */
    @Test
    void shouldRefuseASignedDeliveryAtEachAddressExceptItsOwn() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        long ts = NOW.toEpochMilli();
        var headers = Map.of("Outline-Signature", "t=" + ts + ",s=" + sign(ts, body, SECRET));

        assertThat(List.of(
                        "",
                        "/",
                        "/" + ROUTE.keyId(),
                        "/" + ROUTE.route() + "/more",
                        "/unknown-key/" + ROUTE.routeId(),
                        "/" + ROUTE.keyId() + "/short",
                        "/" + CREDENTIAL.issue().route()))
                .allSatisfy(path -> assertThat(VERIFIER.verify(new WebhookRequest(path, null, body, headers)))
                        .isInstanceOf(VerificationResult.Invalid.class));
    }

    @Test
    void verify_acceptsAWellFormedSignature() {
        byte[] body = "{\"event\":\"documents.update\"}".getBytes(StandardCharsets.UTF_8);
        long ts = NOW.toEpochMilli();
        String header = "t=" + ts + ",s=" + sign(ts, body, SECRET);

        assertThat(VERIFIER.verify(request(header, body))).isInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void verify_rejectsATamperedBody() {
        byte[] signedBody = "{\"event\":\"documents.update\"}".getBytes(StandardCharsets.UTF_8);
        byte[] tamperedBody = "{\"event\":\"documents.delete\"}".getBytes(StandardCharsets.UTF_8);
        long ts = NOW.toEpochMilli();
        String header = "t=" + ts + ",s=" + sign(ts, signedBody, SECRET);

        assertThat(VERIFIER.verify(request(header, tamperedBody))).isInstanceOf(VerificationResult.Invalid.class);
    }

    @Test
    void verify_rejectsAReplayedStaleTimestamp() {
        byte[] body = "{\"event\":\"documents.update\"}".getBytes(StandardCharsets.UTF_8);
        long staleTs = NOW.minusSeconds(301).toEpochMilli();
        String header = "t=" + staleTs + ",s=" + sign(staleTs, body, SECRET);

        VerificationResult result = VERIFIER.verify(request(header, body));
        assertThat(result).isInstanceOf(VerificationResult.StaleTimestamp.class);
        assertThat(((VerificationResult.StaleTimestamp) result).driftSeconds()).isEqualTo(301);
    }

    @Test
    void verify_missingHeaderIsMissingSignature() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThat(VERIFIER.verify(request(null, body))).isInstanceOf(VerificationResult.MissingSignature.class);
    }

    @Test
    void verify_nonNumericTimestampIsMalformed() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = "t=notanumber,s=" + sign(NOW.toEpochMilli(), body, SECRET);

        VerificationResult result = VERIFIER.verify(request(header, body));
        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
        assertThat(((VerificationResult.Invalid) result).reason()).isEqualTo("malformed-timestamp");
    }

    @Test
    void verify_nonHexSignatureIsMalformed() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = "t=" + NOW.toEpochMilli() + ",s=zz"; // 'z' is not a hex digit

        VerificationResult result = VERIFIER.verify(request(header, body));
        assertThat(result).isInstanceOf(VerificationResult.Invalid.class);
        assertThat(((VerificationResult.Invalid) result).reason()).isEqualTo("malformed-signature-hex");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "=",
                ",,,",
                "t=,s=",
                "t=1783252800000",
                "s=00",
                "t=9223372036854775808,s=00",
                "t=-9223372036854775808,s=00",
                "t=1783252800000,s=0",
                "t=1783252800000,s=00",
                "t=1783252800000,s=\u0000\ud800"
            })
    void shouldNotVerifyWhenTheHeaderIsMalformed(String header) {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        assertThat(VERIFIER.verify(request(header, body))).isNotInstanceOf(VerificationResult.Verified.class);
    }

    @Test
    void shouldFailRatherThanRefuseTheSignatureWhenTheHmacIsUnavailable() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        long ts = NOW.toEpochMilli();
        WebhookRequest request = request("t=" + ts + ",s=" + sign(ts, body, SECRET), body);

        try (var mac = mockStatic(Mac.class)) {
            mac.when(() -> Mac.getInstance("HmacSHA256")).thenThrow(new NoSuchAlgorithmException("no provider"));

            assertThatThrownBy(() -> VERIFIER.verify(request))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("HmacSHA256 unavailable");
        }
    }
}
