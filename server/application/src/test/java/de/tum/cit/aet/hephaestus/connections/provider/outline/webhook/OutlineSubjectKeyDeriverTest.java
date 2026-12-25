package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletion;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventHeaders;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The deriver builds {@code outline.<sub>.<event>} subjects (dots → {@code ~}, no case-folding) and a
 * stable, precise dedup key from subscription + event + document id, falling back to a body hash when
 * that triple is incomplete.
 */
class OutlineSubjectKeyDeriverTest extends BaseUnitTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final OutlineSubjectKeyDeriver deriver = new OutlineSubjectKeyDeriver(mapper);

    private JsonNode json(String body) {
        return mapper.readTree(body);
    }

    @Test
    void deriveSubject_sanitizesEventDots() {
        JsonNode payload = json("{\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\"}");
        assertThat(deriver.deriveSubject(payload)).isEqualTo("outline.sub-1.documents~update");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            documents.delete           | {"id":"d","model":{"updatedAt":"2026-12-23T12:00:00.123Z","deletedAt":"2026-12-23T12:00:00.123Z"}} | true
            documents.permanent_delete | {"id":"d","model":{"updatedAt":"2026-12-23T12:00:00Z","deletedAt":"2026-12-23T12:00:00Z"}} | true
            collections.delete         | {"id":"c"}                                                  | true
            documents.delete           | {"id":"d"}                                                  | false
            documents.permanent_delete | {"id":"d","model":null}                                     | false
            documents.delete           | {"id":"d","model":{"updatedAt":"2026-12-23T12:00:00Z"}}     | false
            documents.delete           | {"id":"d","model":{"updatedAt":"2026-12-23T12:00:00Z","deletedAt":null}} | false
            documents.delete           | {"id":"d","model":{"updatedAt":"yesterday","deletedAt":"2026-12-23T12:00:00Z"}} | false
            documents.delete           | {"id":"d","model":{"updatedAt":{},"deletedAt":"2026-12-23T12:00:00Z"}} | false
            documents.delete           | {"model":{"updatedAt":"2026-12-23T12:00:00Z","deletedAt":"2026-12-23T12:00:00Z"}} | false
            collections.delete         | {}                                                          | false
            documents.archive          | {"id":"d","model":{"updatedAt":"2026-12-23T12:00:00Z"}}     | false
            documents.update           | {"id":"d","model":{"updatedAt":"2026-12-23T12:00:00Z"}}     | false
            collections.update         | {"id":"c"}                                                  | false
            """)
    void shouldLetOnlyADeletionThatNeedsNoAnswerOfOutlineReachASuspendedWorkspace(
            String event, String payload, boolean onlyRemoves) {
        var read = deriver.read(
                json("{\"webhookSubscriptionId\":\"s\",\"event\":\"" + event + "\",\"payload\":" + payload + "}"),
                "key/route");

        assertThat(read.onlyRemoves()).isEqualTo(onlyRemoves);
        assertThat(read.whilePaused()).isEqualTo(onlyRemoves);
    }

    @Test
    void shouldNameTheDocumentAndTheCollectionInTheHeaders() {
        assertThat(headers("documents.update", "{\"id\":\"d\",\"model\":{\"collectionId\":\"c\"}}"))
                .containsOnly(
                        Map.entry(ProviderEvent.ROUTE, "key/route"),
                        Map.entry(OutlineEventHeaders.DOCUMENT, "d"),
                        Map.entry(OutlineEventHeaders.COLLECTION, "c"));
        assertThat(headers("collections.create", "{\"id\":\"c\"}"))
                .containsOnly(
                        Map.entry(ProviderEvent.ROUTE, "key/route"), Map.entry(OutlineEventHeaders.COLLECTION, "c"));
        assertThat(headers("documents.update", "{\"id\":7,\"model\":\"none\"}"))
                .containsEntry(ProviderEvent.ROUTE, "key/route")
                .doesNotContainKey(OutlineEventHeaders.COLLECTION);
        assertThat(headers("users.delete", "{\"id\":\"u\"}")).containsOnlyKeys(ProviderEvent.ROUTE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"documents.delete", "documents.permanent_delete", "collections.delete"})
    void shouldGiveADeletionNoHeaderThatAnotherDeletionCouldFind(String event) {
        assertThat(headers(event, "{\"id\":\"d\",\"model\":{\"collectionId\":\"c\"}}"))
                .containsOnlyKeys(ProviderEvent.ROUTE);
    }

    @Test
    void shouldStoreOnlyTheIdsAndTimesOfADeletion() throws Exception {
        byte[] recorded = new ClassPathResource("outline/documents.delete.json").getContentAsByteArray();

        byte[] stored = deriver.contentToStore(recorded);

        assertThat(new String(recorded, StandardCharsets.UTF_8)).contains("Child doc body.");
        assertThat(mapper.readTree(stored)).isEqualTo(json("""
                {"id":"ab0bc10a-53fd-4ebd-a4b3-f500c90ac9dd",
                 "webhookSubscriptionId":"451e2dc4-010e-44e7-8052-8537a3927ba8",
                 "event":"documents.delete","createdAt":"2026-07-11T05:23:27.872Z",
                 "payload":{"id":"aa24a6e9-2993-4877-9397-809a5a42ddb8",
                            "model":{"collectionId":"fbe68839-b131-44e2-bb93-0bc533d39193",
                                     "updatedAt":"2026-07-11T05:23:27.831Z",
                                     "deletedAt":"2026-07-11T05:23:27.831Z"}}}
                """));
        assertThat(OutlineDeletion.in(mapper.readTree(stored)))
                .isEqualTo(OutlineDeletion.in(mapper.readTree(recorded)));
    }

    @Test
    void shouldStoreOnlyTheIdsAndTimesOfAnUpdate() throws Exception {
        byte[] recorded = new ClassPathResource("outline/documents.update.json").getContentAsByteArray();

        assertThat(mapper.readTree(deriver.contentToStore(recorded))).isEqualTo(json("""
                {"id":"c69ae635-fa17-44de-820a-270ff717c3f4",
                 "webhookSubscriptionId":"451e2dc4-010e-44e7-8052-8537a3927ba8",
                 "event":"documents.update","createdAt":"2026-07-11T05:23:18.474Z",
                 "payload":{"id":"7d11d73d-1b36-43e3-9f31-b43e98c69b5b",
                            "model":{"collectionId":"fbe68839-b131-44e2-bb93-0bc533d39193",
                                     "updatedAt":"2026-07-11T05:23:18.441Z"}}}
                """));
    }

    @Test
    void shouldStoreNothingButKnownFieldsOfAnEventThatHephaestusDoesNotHandle() {
        byte[] stored = deriver.contentToStore("""
                {"event":"comments.create","actorId":"u","payload":{"id":"c","model":{"id":"c","data":"words"}}}
                """.getBytes(StandardCharsets.UTF_8));

        assertThat(mapper.readTree(stored)).isEqualTo(json("""
                {"event":"comments.create","payload":{"id":"c","model":{}}}
                """));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", ""})
    void shouldLeaveABodyThatIsNoJsonToThePipeline(String delivery) {
        byte[] body = delivery.getBytes(StandardCharsets.UTF_8);

        assertThat(deriver.contentToStore(body)).isSameAs(body);
    }

    @Test
    void shouldStoreADeletionWithoutATimeSoThatItStillHasNone() {
        byte[] stored = deriver.contentToStore(
                "{\"event\":\"documents.delete\",\"payload\":{\"id\":\"d\"}}".getBytes(StandardCharsets.UTF_8));

        assertThat(OutlineDeletion.in(mapper.readTree(stored))).isEmpty();
        assertThat(mapper.readTree(stored).path("payload").path("id").asString())
                .isEqualTo("d");
    }

    private Map<String, String> headers(String event, String payload) {
        return deriver.read(json("{\"event\":\"" + event + "\",\"payload\":" + payload + "}"), "key/route")
                .headers();
    }

    @Test
    void deriveSubject_fallsBackToUnknownTokens() {
        assertThat(deriver.deriveSubject(json("{}"))).isEqualTo("outline.unknown.unknown");
    }

    @Test
    void deriveDedupKey_isTheDeliveryId_stableAcrossRetries() {
        // Outline retries a failed delivery with the same envelope id — that id is the dedup key.
        byte[] body =
                "{\"id\":\"delivery-1\",\"webhookSubscriptionId\":\"sub-1\",\"event\":\"documents.update\",\"payload\":{\"id\":\"doc-9\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        String first = deriver.deriveDedupKey(body);
        String second = deriver.deriveDedupKey(body);
        assertThat(first).isEqualTo(second).isEqualTo("outline-delivery-1");
    }

    @Test
    void deriveDedupKey_differsForConsecutiveEditsOfTheSameDocument() {
        // Two edits of one document are distinct deliveries; a document-keyed dedup would swallow
        // the second edit inside the provider replay window.
        byte[] first =
                "{\"id\":\"delivery-1\",\"webhookSubscriptionId\":\"s\",\"event\":\"documents.update\",\"payload\":{\"id\":\"a\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        byte[] second =
                "{\"id\":\"delivery-2\",\"webhookSubscriptionId\":\"s\",\"event\":\"documents.update\",\"payload\":{\"id\":\"a\"}}"
                        .getBytes(StandardCharsets.UTF_8);
        assertThat(deriver.deriveDedupKey(first)).isNotEqualTo(deriver.deriveDedupKey(second));
    }

    @Test
    void deriveDedupKey_withoutDeliveryId_differsAcrossDistinctBodies() {
        byte[] update = "{\"webhookSubscriptionId\":\"s\",\"event\":\"documents.update\",\"payload\":{\"id\":\"a\"}}"
                .getBytes(StandardCharsets.UTF_8);
        byte[] delete = "{\"webhookSubscriptionId\":\"s\",\"event\":\"documents.delete\",\"payload\":{\"id\":\"a\"}}"
                .getBytes(StandardCharsets.UTF_8);
        assertThat(deriver.deriveDedupKey(update)).isNotEqualTo(deriver.deriveDedupKey(delete));
    }

    @Test
    void deriveDedupKey_fallsBackToBodyHashWithoutDeliveryId() {
        byte[] body =
                "{\"webhookSubscriptionId\":\"s\",\"event\":\"documents.update\"}".getBytes(StandardCharsets.UTF_8);
        assertThat(deriver.deriveDedupKey(body)).startsWith("outline-").hasSize("outline-".length() + 32);
    }
}
