package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineWebhookSigningSecret.Issued;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookIngestPipeline;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookPropertiesFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

/** Which deliveries the public endpoint of Outline takes, and which route it records for them. */
class OutlineWebhookControllerTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");
    private static final byte[] BODY =
            "{\"id\":\"delivery-1\",\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\"}"
                    .getBytes(StandardCharsets.UTF_8);

    private final OutlineWebhookSigningSecret outlineWebhookSigningSecret =
            credential("routing-key-for-outline-controller-tests");
    private final Issued issued = outlineWebhookSigningSecret.issue();

    @Mock
    private WebhookIngestPipeline pipeline;

    private OutlineWebhookController controller;

    @BeforeEach
    void setUp() {
        controller = new OutlineWebhookController(
                pipeline,
                outlineWebhookSigningSecret,
                new OutlineWebhookSignatureVerifier(Clock.fixed(NOW, ZoneOffset.UTC)),
                new OutlineSubjectKeyDeriver(JsonMapper.builder().build()));
    }

    @Test
    void shouldPublishASignedDeliveryWithTheRouteThatVerifiedIt() throws IOException {
        doReturn(ResponseEntity.accepted().build())
                .when(pipeline)
                .publishAuthenticated(any(), any(), anyMap(), any(), anyString(), anyMap());

        assertThat(deliver(issued, signature(issued.signingSecret(), NOW)).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);

        verify(pipeline)
                .publishAuthenticated(
                        eq(IntegrationKind.OUTLINE),
                        eq(BODY),
                        anyMap(),
                        any(),
                        eq("outline-delivery-1"),
                        eq(Map.of(OutlineDeliveryRoute.ROUTE, issued.route())));
    }

    @Test
    void shouldRefuseADeliveryOnARouteOfAnotherKey() throws IOException {
        Issued foreign = credential("another-routing-key-for-outline-tests").issue();

        assertRefused(foreign, signature(foreign.signingSecret(), NOW));
    }

    @Test
    void shouldRefuseADeliveryThatIsSignedForAnotherRoute() throws IOException {
        assertRefused(issued, signature(outlineWebhookSigningSecret.issue().signingSecret(), NOW));
    }

    @Test
    void shouldRefuseADeliveryWithoutASignatureOrWithAnOldOne() throws IOException {
        assertRefused(issued, null);
        assertRefused(issued, signature(issued.signingSecret(), NOW.minusSeconds(3600)));
    }

    private void assertRefused(Issued route, @Nullable String signature) throws IOException {
        assertThat(deliver(route, signature).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(pipeline);
    }

    private ResponseEntity<?> deliver(Issued route, @Nullable String signature) throws IOException {
        var request = new MockHttpServletRequest();
        request.setContent(BODY);
        if (signature != null) request.addHeader("Outline-Signature", signature);
        return controller.ingest(route.keyId(), route.routeId(), request);
    }

    private static OutlineWebhookSigningSecret credential(String key) {
        return new OutlineWebhookSigningSecret(
                WebhookPropertiesFixture.withRouting(new WebhookProperties.Routing(key, null)));
    }

    private static String signature(String secret, Instant at) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((at.toEpochMilli() + ".").getBytes(StandardCharsets.UTF_8));
            return "t=" + at.toEpochMilli() + ",s=" + HexFormat.of().formatHex(mac.doFinal(BODY));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
