package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.VerificationResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier.WebhookRequest;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentNotice;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineDeliveryFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineWebhookSigningSecret;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Drives {@link OutlineWebhookSignatureVerifier}, {@link OutlineSubjectKeyDeriver},
 * {@link OutlineSubjectParser}, and {@link OutlineWebhookEventHandler} end-to-end against every
 * committed Outline webhook delivery body under {@code src/test/resources/integrations/outline}, captured live from
 * a self-hosted Outline instance's {@code webhook_deliveries} table rather than hand-authored.
 *
 * <p>For each fixture: (1) the raw bytes verify under a signature computed over them with a test
 * route secret — proving the verifier's HMAC-over-exact-bytes contract survives real Outline JSON
 * formatting/whitespace; (2) the publisher-side subject the deriver builds falls under the
 * consumer-side subscription filter and the parser collapses it onto the handler's single logical key;
 * (3) the handler routes on the fixture's real {@code event} + {@code payload.id} — every committed
 * fixture carries a payload id, so a {@code documents.*} delivery refreshes that exact document and
 * appends the exact actor/clock to the event log (the no-id workspace-reconcile fallback is covered by
 * the hand-built {@code OutlineWebhookEventHandlerTest}), while a {@code collections.*} delivery
 * refreshes the catalog instead.
 */
class OutlineWebhookFixtureRoutingTest extends BaseUnitTest {

    private static final Path FIXTURE_DIR = Paths.get("src/test/resources/integrations/outline");
    private static final OutlineWebhookSigningSecret CREDENTIAL = new OutlineWebhookSigningSecret(
            new WebhookRoutingProperties("routing-key-for-outline-fixture-tests", null));
    private static final Instant NOW = Instant.parse("2026-07-11T06:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final long WORKSPACE_ID = 42L;
    private static final String ROUTE = "key/route";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final OutlineSubjectKeyDeriver DERIVER = new OutlineSubjectKeyDeriver(MAPPER);
    private static final OutlineSubjectParser PARSER = new OutlineSubjectParser();

    @Mock
    private OutlineConnectionResolver deliveries;

    @Mock
    private OutlineDocumentSyncService syncService;

    @Mock
    private OutlineMirrorRetentionService retention;

    static Stream<Path> fixtures() throws IOException {
        if (!Files.isDirectory(FIXTURE_DIR)) {
            return Stream.empty();
        }
        try (Stream<Path> files = Files.list(FIXTURE_DIR)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList().stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void everyRealDeliveryFixture_verifiesRoutesAndActsCorrectly(Path fixture) throws IOException {
        byte[] body = Files.readAllBytes(fixture);
        JsonNode payload = MAPPER.readTree(body);
        String subscriptionId = payload.path("webhookSubscriptionId").asString("");
        String event = payload.path("event").asString("");
        String payloadId = payload.path("payload").path("id").asString("");

        assertThat(subscriptionId)
                .as("fixture %s must carry a subscription id", fixture.getFileName())
                .isNotBlank();
        assertThat(event)
                .as("fixture %s must carry an event name", fixture.getFileName())
                .isNotBlank();
        assertThat(payloadId)
                .as("fixture %s must carry a payload id", fixture.getFileName())
                .isNotBlank();

        byte[] kept = keptOfTheVerifiedDelivery(body);
        assertNoContentIsKept(payload, kept);
        String subject = verifySubjectRoundTrip(payload, subscriptionId, event);
        verifyHandlerRouting(subject, kept, subscriptionId, event, payload.path("payload"));

        // The subject the deriver actually emitted for this fixture round-trips through the parser too.
        assertThat(PARSER.parse(subject).kind()).isEqualTo(IntegrationKind.OUTLINE);
    }

    private byte[] keptOfTheVerifiedDelivery(byte[] body) {
        OutlineWebhookSignatureVerifier verifier = new OutlineWebhookSignatureVerifier(CLOCK, CREDENTIAL, DERIVER);
        var route = CREDENTIAL.issue();
        long ts = NOW.toEpochMilli();
        String header = "t=" + ts + ",s=" + sign(ts, body, route.signingSecret().getBytes(StandardCharsets.UTF_8));

        VerificationResult result = verifier.verify(
                new WebhookRequest("/" + route.route(), null, body, Map.of("Outline-Signature", header)));

        assertThat(result).isInstanceOf(VerificationResult.Verified.class);
        return Objects.requireNonNull(((VerificationResult.Verified) result).content())
                .get();
    }

    /** Each captured document delivery has the text, the title and the author. The inbox may hold none of them. */
    private void assertNoContentIsKept(JsonNode delivery, byte[] kept) {
        String stored = new String(kept, StandardCharsets.UTF_8);
        JsonNode model = delivery.path("payload").path("model");
        var content = new ArrayList<JsonNode>(List.of(delivery.path("actorId"), model.path("urlId")));
        if (delivery.path("event").asString().startsWith("documents.")) {
            content.addAll(List.of(
                    model.path("text"),
                    model.path("title"),
                    model.path("createdBy").path("name")));
        } else {
            content.add(model.path("name"));
        }
        assertThat(content)
                .extracting(value -> value.asString(""))
                .allSatisfy(value -> assertThat(value)
                        .isNotBlank()
                        .satisfies(text -> assertThat(stored).doesNotContain(text)));
        JsonNode about = MAPPER.readTree(kept).path("payload");
        assertThat(about.propertyNames()).containsExactlyInAnyOrder("id", "model");
        assertThat(about.path("model").propertyNames())
                .isSubsetOf("revision", "collectionId", "updatedAt", "archivedAt", "deletedAt");
    }

    private String verifySubjectRoundTrip(JsonNode payload, String subscriptionId, String event) {
        String subject = DERIVER.deriveSubject(payload);
        String sanitizedEvent = event.toLowerCase(Locale.ROOT).replace('.', '~');
        assertThat(subject).isEqualTo("outline." + subscriptionId + "." + sanitizedEvent);

        assertThat(PARSER.parse(subject)).isEqualTo(new EventTypeKey(IntegrationKind.OUTLINE, "document"));
        return subject;
    }

    private void verifyHandlerRouting(
            String subject, byte[] kept, String subscriptionId, String event, JsonNode payload) {
        String payloadId = payload.path("id").asString("");
        var grant = OutlineClientFixture.access(
                WORKSPACE_ID,
                "team-1",
                "https://wiki.example.com",
                new ConnectionFencingToken(71L, IntegrationKind.OUTLINE, 2L, 4L));
        boolean deletes = event.equals("documents.delete");
        if (deletes)
            when(deliveries.forDeletion(subscriptionId, ROUTE))
                    .thenReturn(Optional.of(grant.grant().connection()));
        else {
            when(deliveries.forDelivery(subscriptionId, ROUTE)).thenReturn(Optional.of(grant));
            when(deliveries.isCurrent(grant)).thenReturn(true);
        }
        var delivery = new OutlineDeliveryFixture(deliveries, WORKSPACE_ID);
        var handler = OutlineHandlers.refresh(delivery.access(), syncService, retention);
        delivery.handle(handler, subject, kept, ROUTE);

        if (deletes) {
            // The recorded deletion of a real server carries its time, so nobody asks Outline about it.
            var at = Instant.parse(payload.path("model").path("updatedAt").asString());
            verify(retention)
                    .applyDeletion(
                            eq(new Removal(grant.grant().connection(), Resource.DOCUMENT, payloadId, at)), any());
            verifyNoInteractions(syncService);
        } else if (event.startsWith("documents.")) {
            var model = payload.path("model");
            verify(syncService)
                    .refreshDocument(
                            eq(grant),
                            eq(event),
                            eq(payloadId),
                            eq(new OutlineDocumentNotice(
                                    model.path("collectionId").asString(),
                                    Instant.parse(model.path("updatedAt").asString()),
                                    null)),
                            any());
        } else if (event.startsWith("collections.")) {
            verify(syncService).refreshCollectionCatalog(eq(grant), any());
        } else {
            throw new AssertionError("Unhandled fixture event prefix: " + event);
        }
    }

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
}
