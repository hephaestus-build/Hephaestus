package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The account export reads the words of a conversation receipt from the answer that showed them, as the export binds
 * the account, not from the receipt. So a redaction of the answer, or of its show_feedback result, leaves none in a
 * later export, and expires the ready export that holds them.
 */
class FeedbackConversationExportIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    AccountExportService exports;

    @Autowired
    OwnerScope owners;

    @Autowired
    ConversationRedaction redaction;

    @Test
    void shouldExportTheAnswerWordsOnlyWhileTheAnswerStands() {
        var row = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        var shown = new ShownConversationAnswers(jdbc, transactionManager, owners).show(row, "Try a focused test.");

        var standing = export();
        assertThat(piecesOf(standing.bundle(), row)).singleElement().satisfies(piece -> {
            assertThat(piece.path("kind").asString()).isEqualTo("CHAT_TURN");
            assertThat(piece.path("body").asString()).isEqualTo("Try a focused test.");
        });

        redact(shown.answer());

        assertThat(exports.downloadPayload(standing.id(), PersonActFixture.self(developerId)))
                .as("the ready export that holds the redacted words serves them no more")
                .isEmpty();
        assertNoWordsIn(export(), row);
    }

    @Test
    void shouldExpireTheReadyExportWhenOnlyTheShowFeedbackResultIsRedacted() {
        var row = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        var shown = new ShownConversationAnswers(jdbc, transactionManager, owners).show(row, "Try a focused test.");
        var standing = export();
        assertThat(standing.bundle().toString()).contains("Try a focused test.");

        redact(shown.result());

        assertThat(exports.downloadPayload(standing.id(), PersonActFixture.self(developerId)))
                .as("the words need the show_feedback result too, so its redaction expires the ready export")
                .isEmpty();
        assertNoWordsIn(export(), row);
    }

    private void redact(UUID entry) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            owners.ofJob(developerId);
            redaction.redact(List.of(entry));
        });
    }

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
        new ShownConversationAnswers(jdbc, transactionManager, owners)
                .unbound(row, "Words that the upgrade kept on the receipt.", null);

        assertThat(piecesOf(export().bundle(), row))
                .as("the copy is the only home of a migrated receipt's words")
                .singleElement()
                .satisfies(piece -> assertThat(piece.path("body").asString())
                        .isEqualTo("Words that the upgrade kept on the receipt."));
    }

    @Test
    void shouldExportNoWordsOfAReceiptOfThisReleaseWhoseAnswerWasDeleted() {
        var row = piece(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, AT);
        new ShownConversationAnswers(jdbc, transactionManager, owners).unbound(row, null, AT.minusSeconds(5));

        assertNoWordsIn(export(), row);
    }

    /** A ready export and its bundle. */
    private record Download(long id, JsonNode bundle) {}

    /** A fresh export of the developer's account, as it is offered for download. */
    private Download export() {
        var act = PersonActFixture.self(developerId);
        long id = Objects.requireNonNull(exports.requestExport(act).getId());
        await().atMost(Duration.ofSeconds(30))
                .until(() -> !List.of("PENDING", "PROCESSING").contains(status(id, act)));
        assertThat(status(id, act)).isEqualTo("READY");
        byte[] payload = exports.downloadPayload(id, act).orElseThrow();
        return new Download(id, mapper.readTree(new String(payload, StandardCharsets.UTF_8)));
    }

    private String status(long export, PersonAct act) {
        return exports.status(export, act).orElseThrow().status();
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
