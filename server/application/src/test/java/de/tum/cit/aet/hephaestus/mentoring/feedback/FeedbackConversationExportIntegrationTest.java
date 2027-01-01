package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * The account export shows the words of a conversation receipt only where the receipt itself stores them. A receipt of
 * this release stores none.
 */
class FeedbackConversationExportIntegrationTest extends AbstractFeedbackIntegrationTest implements EmptyConversationHistory {
    @Autowired
    AccountExportService exports;

    private static void assertNoWordsIn(Download later, Feedback row) {
        assertThat(piecesOf(later.bundle(), row))
                .as("the receipt stays, and the export shows none of its words")
                .singleElement()
                .satisfies(piece -> {
                    assertThat(piece.path("kind").asString()).isEqualTo("CHAT_TURN");
                    assertThat(piece.hasNonNull("body")).isFalse();
                });
        assertThat(later.bundle().toString())
                .as("no copy of the redacted words leaves in the export")
                .doesNotContain("Try a focused test.");
    }

    @Test
    void shouldExportTheStoredWordsOfAReceiptThatThe10UpgradeBroughtFrom0x() {
        var row = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        ChatReceipts.insert(jdbc, row, "Words that the upgrade kept on the receipt.", null);

        assertThat(piecesOf(export().bundle(), row))
                .as("the copy is the only home of a migrated receipt's words")
                .singleElement()
                .satisfies(piece -> assertThat(piece.path("body").asString())
                        .isEqualTo("Words that the upgrade kept on the receipt."));
    }

    @Test
    void shouldExportNoWordsOfAReceiptOfThisReleaseWhoseAnswerWasDeleted() {
        var row = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        ChatReceipts.insert(jdbc, row, null, AT.minusSeconds(5));

        assertNoWordsIn(export(), row);
    }

    /** A ready export and its bundle. */
    private record Download(long id, JsonNode bundle) {}

    /** A fresh export of the developer's account, as it is offered for download. */
    private Download export() {
        var act = PersonActFixture.self(developerId);
        long id = Objects.requireNonNull(exports.requestExport(act).getId());
        await().atMost(Duration.ofSeconds(30))
                .until(() -> exports.downloadPayload(id, act).isPresent());
        byte[] payload = exports.downloadPayload(id, act).orElseThrow();
        return new Download(id, mapper.readTree(new String(payload, StandardCharsets.UTF_8)));
    }

    private static List<JsonNode> piecesOf(JsonNode export, Feedback row) {
        var received = StreamSupport.stream(export.path("feedbackReceived").spliterator(), false)
                .filter(entry ->
                        entry.path("feedbackId").asString().equals(row.getId().toString()))
                .toList();
        assertThat(received).as("the export holds the delivered feedback").hasSize(1);
        return StreamSupport.stream(received.getFirst().path("pieces").spliterator(), false)
                .toList();
    }
}
