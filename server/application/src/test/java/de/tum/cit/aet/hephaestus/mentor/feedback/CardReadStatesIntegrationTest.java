package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.CopyEditState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** One method per copy state that MB-CMD-1 reaches (CARD-COMMANDS § 12), plus the rows of § 11 G1 to G10. */
@WithAdminUser
class CardReadStatesIntegrationTest extends AbstractFeedbackIntegrationTest {

    private static final String WORDS = "Add a focused regression test.";

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    WebTestClient client;

    @Autowired
    OwnerScope owners;

    @Autowired
    FeedbackCardService cards;

    @Autowired
    SqlStatementCounter statements;

    @MockitoSpyBean
    ResultVisibilityPolicy resultVisibility;

    /**
     * Evidence authorization has its own tests. A fixture result has no capture custody and its item no repository, so
     * the real policy shows none of it. Here the page shows each result it reads, so a card on evidence is a full card.
     * Every other check of the policy stays real.
     */
    @BeforeEach
    void showTheEvidence() {
        doAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()))
                .when(resultVisibility)
                .permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class));
    }

    @Test
    void shouldShowACommandOnlyInTheWorkspaceOfItsFeedback() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var copy = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var id = openCommand(page, copy);
        var tx = new TransactionTemplate(transactionManager);
        String query = "SELECT operation_id FROM card_command WHERE operation_id=?";
        tx.executeWithoutResult(status -> {
            assertThat(jdbc.queryForList(query, UUID.class, id)).isEmpty();
            String export = """
                    SELECT item::text FROM public.card_command_export(jsonb_build_array(
                        jsonb_build_object('operation_id', ?::uuid, 'workspace_id', ?::bigint))) item
                    """;
            assertThat(jdbc.queryForList(export, String.class, id, workspace.getId() + 1))
                    .isEmpty();
            assertThat(jdbc.queryForList(export, String.class, id, workspace.getId()))
                    .singleElement()
                    .satisfies(item -> assertThat(mapper.readTree(item).propertyNames())
                            .containsExactlyInAnyOrder("operation_id", "workspace_id"));
            owners.ofWorkspaceJob(workspace.getId() + 1);
            assertThat(jdbc.queryForList(query, UUID.class, id)).isEmpty();
            assertThat(jdbc.update("DELETE FROM card_command WHERE operation_id=?", id))
                    .isZero();
        });
        tx.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            assertThat(jdbc.queryForList(query, UUID.class, id)).containsExactly(id);
        });
    }

    /** The practice page reads the summaries of all its cards at once, also through replaced copies. */
    @Test
    void shouldSummarizeManyCardsWithTheStatementsOfOne() {
        var ids = new ArrayList<UUID>(List.of(replacedThenStaged()));
        var one = statements.measure(
                () -> cards.copies(workspace.getId(), developerId, ids, false).summaries());
        for (int more = 0; more < 3; more++) ids.add(replacedThenStaged());

        var many = statements.measure(
                () -> cards.copies(workspace.getId(), developerId, ids, false).summaries());

        assertThat(many.value())
                .containsOnlyKeys(ids)
                .allSatisfy((id, summary) -> assertThat(summary.state()).isEqualTo(FeedbackCardCopyState.STAGED));
        assertThat(many.sent()).hasSameSizeAs(one.sent());
    }

    @Test
    void shouldReadNoneWithoutACopyOnTheWorkAndRecordNothing() {
        var page = page(reviewId, FeedbackState.READY, null);

        var card = read(page);

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands");
        assertThat(card.path("copyState").asString()).isEqualTo("NONE");
        assertThat(card.path("item").path("id").asString()).isEqualTo(Long.toString(itemId));
        var after =
                feedback.findByIdAndWorkspaceId(page.getId(), workspace.getId()).orElseThrow();
        assertThat(after.getState()).isEqualTo(FeedbackState.READY);
        assertThat(after.getDeliveredAt()).isNull();
    }

    @Test
    void shouldReadStagedWithItsWordsProblemsAndTheSendsDeadline() {
        var result = negativeResult();
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.FILE_NOTE, 2, FeedbackCopyState.PLANNED);
        bind(onWork, result);
        Instant deadline = AT.plus(Duration.ofHours(2));
        sendQueue.queueBySeal(onWork, deadline);

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder(
                        "copyState", "item", "revision", "allowedCommands", "deadlineAt", "words", "problems");
        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(Instant.parse(card.path("deadlineAt").asString())).isEqualTo(deadline);
        assertWords(card.path("words"));
        assertStatedProblem(card.path("problems"), result.getId());
    }

    /** The same staged copy as above, on a card whose evidence the page does not show: the card shows no words. */
    @Test
    void shouldReadStagedWithoutWordsOrProblemsOnACopyOnlyCard() {
        var result = negativeResult();
        var page = copyOnlyPage(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        bind(onWork, result);
        Instant deadline = AT.plus(Duration.ofHours(2));
        sendQueue.queueBySeal(onWork, deadline);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(Instant.parse(card.path("deadlineAt").asString())).isEqualTo(deadline);
        assertThat(card.path("words").path("summary").isMissingNode()).isTrue();
        assertThat(card.path("words").path("notes").isEmpty()).isTrue();
        assertThat(card.path("problems").isEmpty()).isTrue();
    }

    @Test
    void shouldReadStagedWithoutADeadlineWhenTheSendHasNone() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands", "words", "problems");
        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(card.path("problems").isEmpty()).isTrue();
    }

    @Test
    void shouldReadPostingWhileTheSendRuns() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        sendQueue.queue(onWork, FeedbackSendAction.POST, FeedbackSendState.PENDING);

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands", "startedAt");
        assertThat(card.path("copyState").asString()).isEqualTo("POSTING");
        assertThat(Instant.parse(card.path("startedAt").asString())).isEqualTo(AT);
    }

    @Test
    void shouldReadReadbackFailedAfterTheSendEndedUnconfirmed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        jdbc.update("UPDATE feedback_copy SET readback='UNKNOWN' WHERE id=?", summary.getId());

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands", "startedAt");
        assertThat(card.path("copyState").asString()).isEqualTo("READBACK_FAILED");
        assertThat(Instant.parse(card.path("startedAt").asString())).isEqualTo(AT);
    }

    @Test
    void shouldReadPostedWithItsCopiesAndProblems() {
        var result = negativeResult();
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        bind(onWork, result);

        var card = read(page);

        assertPosted(card, AT, summary);
        assertStatedProblem(card.path("problems"), result.getId());
        assertThat(allowed(card)).containsExactly("WITHDRAW");
    }

    @Test
    void shouldReadPostedWhileAWithdrawnCopyIsStillOnTheWork() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        withdraw(onWork, AT.plusSeconds(60), secondAccount());
        removal(summary, "TRANSIENT", " Provider correction is not confirmed.");

        var card = read(page);
        assertPosted(card, AT, summary);
        // The retraction left the copy, so the person can withdraw it; whose withdrawal it was stays hidden (G22).
        assertThat(allowed(card)).containsExactly("WITHDRAW");
    }

    /** The removal can succeed once the workspace uses the account that wrote the copy again. */
    @Test
    void shouldOfferTheWithdrawalAgainForACopyOfAnotherAccount() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        removal(summary, null, "Another account than the current one wrote the posted copy.");
        jdbc.update("UPDATE feedback_copy SET stop_reason='WRITTEN_BY_ANOTHER_ACCOUNT' WHERE id=?", summary.getId());

        var card = read(page);

        assertPosted(card, AT, summary);
        assertThat(allowed(card)).containsExactly("WITHDRAW");
    }

    /** A restore without an answer can have put the words back before the person withdrew them again. */
    @Test
    void shouldReadPostedWhileTheRestoreOfAWithdrawnCopyIsUnconfirmed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        removal(summary, "TRANSIENT", " Provider correction is not confirmed.");

        var card = read(page);

        assertPosted(card, AT, summary);
        assertThat(allowed(card)).containsExactly("WITHDRAW");
    }

    /** The person asked for the removal, so no command is left while it waits or after it. */
    @Test
    void shouldReadTheRemovalUntilTheCommentIsGone() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        jdbc.update(
                "UPDATE feedback_copy SET removal_asked_at=? WHERE id=?",
                Timestamp.from(AT.plusSeconds(60)),
                summary.getId());

        var asked = read(page);
        assertThat(asked.path("copyState").asString()).isEqualTo("REMOVAL_ASKED");
        assertThat(allowed(asked)).isEmpty();

        jdbc.update("UPDATE feedback_copy SET state='RETRACTED' WHERE id=?", summary.getId());
        var removed = read(page);
        assertThat(removed.path("copyState").asString()).isEqualTo("REMOVED");
        assertThat(allowed(removed)).isEmpty();
    }

    /** A removal that no retry can make, such as one that the provider cannot make, is not offered again (G22). */
    @Test
    void shouldOfferNoWithdrawalAgainWhenTheRemovalCannotSucceed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        removal(summary, null, "This provider cannot correct the posted copy.");

        var card = read(page);
        assertPosted(card, AT, summary);
        assertThat(allowed(card)).isEmpty();
    }

    /** Past approval states give the same hidden card and revision (G7, G21). */
    @Test
    void shouldKeepTheRevisionWhenOnlyTheStoredApprovalStateDiffers() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.AWAITING_APPROVAL, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        var before = read(page);
        assertHidden(before, "NONE");

        jdbc.update("UPDATE feedback SET state='REJECTED' WHERE id=?", onWork.getId());

        var after = read(page);
        assertHidden(after, "NONE");
        assertThat(after.path("revision")).isEqualTo(before.path("revision"));
    }

    @Test
    void shouldKeepTheRevisionOfAHiddenCardWhenAnAdminWithdraws() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        var before = read(page);

        withdraw(onWork, AT.plusSeconds(60), secondAccount());

        var after = read(page);
        assertHidden(after, "NONE");
        assertThat(after.path("revision")).isEqualTo(before.path("revision"));
    }

    /** A send of the copy shows only in what the card allows, and that alone changes the revision (G16, G21). */
    @Test
    void shouldAllowNothingAndChangeTheRevisionWhileASendOfThePostedCopyWaits() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var before = read(page);

        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);

        var after = read(page);
        assertPosted(after, AT, summary);
        assertThat(allowed(after)).isEmpty();
        assertThat(after.path("revision")).isNotEqualTo(before.path("revision"));
    }

    /** The card's body alone changes the revision (G21). */
    @Test
    void shouldChangeTheRevisionWhenOnlyWhatTheCardShowsChanges() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var note = copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.POSTED);
        var before = read(page);

        jdbc.update("UPDATE feedback_copy SET state='RETRACTED' WHERE id=?", note.getId());

        var after = read(page);
        assertPosted(after, AT, summary);
        assertThat(allowed(after)).isEqualTo(allowed(before)).containsExactly("WITHDRAW");
        assertThat(after.path("revision")).isNotEqualTo(before.path("revision"));
    }

    /** The open command alone changes the revision (G21). */
    @Test
    void shouldChangeTheRevisionWithTheOpenCommand() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        UUID first = openCommand(page, onWork);
        var before = read(page);

        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE card_command SET state='DONE', settled_at=now() WHERE operation_id=?", first);
        UUID second = openCommand(page, onWork);

        var after = read(page);
        assertThat(allowed(after)).isEmpty();
        assertThat(after.path("pendingCommand").path("operationId").asString()).isEqualTo(second.toString());
        assertThat(after.path("revision")).isNotEqualTo(before.path("revision"));
    }

    @Test
    void shouldReadAPartialPostAsPosted() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.FAILED, null, null);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.FAILED);

        assertPosted(read(page), AT, summary);
    }

    /**
     * Until an edit of the same review is on each comment, the card reads the copy that it edits, with the links to all
     * comments and the withdrawal. It says how far the edit is.
     */
    @ParameterizedTest
    @CsvSource({
        "UNCONFIRMED, PLANNED, RUNNING",
        "UNCONFIRMED, WRITE_STARTED, PARTIAL",
        "FAILED, FAILED, PARTIAL",
        "DELIVERED, WITHHELD, PARTIAL"
    })
    void shouldReadTheEditedCopyWhenOnlyAPartOfTheEditIsOnTheWork(
            FeedbackState state, FeedbackCopyState other, CopyEditState expected) {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var note = copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.POSTED);
        var edit = edit(onWork, state, AT.plus(Duration.ofHours(1)));
        copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(edit, FeedbackCopyKind.LINE_NOTE, 1, other);
        if (other == FeedbackCopyState.PLANNED)
            sendQueue.queue(edit, FeedbackSendAction.EDIT, FeedbackSendState.PENDING);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("copies"))
                .extracting(ref -> ref.path("id").asString())
                .containsExactlyInAnyOrder(
                        summary.getId().toString(), note.getId().toString());
        assertThat(card.path("edit").asString()).isEqualTo(expected.name());
        assertThat(allowed(card)).containsExactly("WITHDRAW");
    }

    /** The card of the later review reads the row of its edit. No command applies while the send of that row runs. */
    @ParameterizedTest
    @CsvSource({"READY, PLANNED", "UNCONFIRMED, POSTED"})
    void shouldLinkAllCommentsWhileTheEditOfALaterReviewRuns(FeedbackState state, FeedbackCopyState first) {
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var note = copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.POSTED);
        UUID later = review();
        var page = page(later, FeedbackState.DELIVERED, AT.plus(Duration.ofHours(1)));
        var edit = laterEdit(later, state, onWork);
        copy(edit, FeedbackCopyKind.SUMMARY, 0, first);
        copy(edit, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        sendQueue.queue(edit, FeedbackSendAction.EDIT, FeedbackSendState.PENDING);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo("RUNNING");
        assertThat(card.path("copies"))
                .hasSize(2)
                .extracting(ref -> ref.path("id").asString())
                .contains(note.getId().toString());
        assertThat(allowed(card)).isEmpty();
    }

    /** A comment that failed early fails the whole row while the rest of the edit still waits. */
    @ParameterizedTest
    @CsvSource({"PENDING, RUNNING", "DONE, PARTIAL"})
    void shouldSayHowFarTheEditOfALaterReviewIsAfterOneOfItsCommentsFailed(
            FeedbackSendState send, CopyEditState expected) {
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.POSTED);
        UUID later = review();
        var page = page(later, FeedbackState.DELIVERED, AT.plus(Duration.ofHours(1)));
        var edit = laterEdit(later, FeedbackState.FAILED, onWork);
        var changed = copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(edit, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.FAILED);
        sendQueue.queue(edit, FeedbackSendAction.EDIT, send);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo(expected.name());
        assertThat(card.path("copies"))
                .extracting(ref -> ref.path("id").asString())
                .containsExactly(changed.getId().toString());
    }

    /** An edit changes comments that are on the work, so an unknown result of a write never takes them off the card. */
    @ParameterizedTest
    @CsvSource({"POSTED", "WRITE_STARTED"})
    void shouldLinkAllCommentsAfterTheEditOfALaterReviewEndedUnconfirmed(FeedbackCopyState first) {
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var note = copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.POSTED);
        UUID later = review();
        var page = page(later, FeedbackState.DELIVERED, AT.plus(Duration.ofHours(1)));
        var edit = laterEdit(later, FeedbackState.UNCONFIRMED, onWork);
        copy(edit, FeedbackCopyKind.SUMMARY, 0, first);
        copy(edit, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);
        sendQueue.queue(edit, FeedbackSendAction.EDIT, FeedbackSendState.DONE);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo("PARTIAL");
        assertThat(card.path("copies"))
                .hasSize(2)
                .extracting(ref -> ref.path("id").asString())
                .contains(note.getId().toString());
        assertThat(allowed(card)).isEmpty();
    }

    @Test
    void shouldSayThatTheEditOfTheOnlyCommentIsUnconfirmed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var edit = edit(onWork, FeedbackState.UNCONFIRMED, AT.plus(Duration.ofHours(1)));
        copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        sendQueue.queue(edit, FeedbackSendAction.EDIT, FeedbackSendState.DONE);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo("PARTIAL");
        assertThat(allowed(card)).containsExactly("WITHDRAW");
    }

    /** The withdrawal stops the edit, so what is still on the work waits only to be taken off. */
    @ParameterizedTest
    @EnumSource(names = {"PENDING", "DONE"})
    void shouldNotNameTheEditOfAWithdrawnCopy(FeedbackSendState send) {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.RETRACTED);
        var edit = edit(onWork, FeedbackState.UNCONFIRMED, AT.plus(Duration.ofHours(1)));
        copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(edit, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        sendQueue.queue(edit, FeedbackSendAction.EDIT, send);
        withdraw(onWork, AT.plus(Duration.ofHours(2)), developerId);

        var card = read(page);

        assertPosted(card, AT, summary);
        assertThat(card.has("edit")).isFalse();
    }

    /** Every comment keeps the same words, so the card has nothing to say about the edit. */
    @Test
    void shouldNotNameAnEditThatChangedNoComment() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var edit = edit(onWork, FeedbackState.FAILED, AT.plus(Duration.ofHours(1)));
        copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.FAILED);

        assertPosted(read(page), AT, summary);
    }

    @Test
    void shouldReadTheNewestEditOfARepairedCopy() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.REPLACED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        Instant editedAt = AT.plus(Duration.ofHours(1));
        var edit = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body(WORDS)
                .composition(JsonNodeFactory.instance
                        .objectNode()
                        .put("editOf", onWork.getId().toString()))
                .replacesId(onWork.getId())
                .createdAt(editedAt)
                .deliveredAt(editedAt)
                .build());
        var edited = copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);

        assertPosted(read(page), editedAt, edited);
    }

    /** A note that was held back, failed or never sent did not reach the work, so the withdrawn words leave it out (F8). */
    @Test
    void shouldLeaveOutOfTheWithdrawnWordsEveryNoteThatNeverReachedTheWork() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WITHHELD);
        copy(onWork, FeedbackCopyKind.FILE_NOTE, 2, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 3, FeedbackCopyState.FAILED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 4, FeedbackCopyState.PLANNED);
        withdraw(onWork, AT.plusSeconds(60), developerId);

        var notes = read(page).path("words").path("notes");

        assertThat(notes.size()).isEqualTo(1);
        assertThat(notes.get(0).path("kind").asString()).isEqualTo("FILE_NOTE");
    }

    /** The summary is in the withdrawn words only while its own copy reached the work (F8). */
    @Test
    void shouldLeaveOutOfTheWithdrawnWordsASummaryThatNeverReachedTheWork() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        copy(onWork, FeedbackCopyKind.FILE_NOTE, 1, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);

        assertNotesOnly(read(page).path("words"));
    }

    /** The person's withdrawal stays as the person saw it after an admin's later one, with nothing to undo (G25). */
    @Test
    void shouldKeepThePersonsWithdrawalWhenAnAdminWithdrawsLater() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        Instant withdrawnAt = AT.plusSeconds(60);
        withdraw(onWork, withdrawnAt, developerId);
        var before = read(page);
        assertThat(allowed(before)).containsExactly("POST_EXACT");

        withdraw(onWork, AT.plusSeconds(120), secondAccount());

        var after = read(page);
        assertThat(after.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(after.path("withdrawnBy").asString()).isEqualTo("PERSON");
        assertThat(Instant.parse(after.path("withdrawnAt").asString())).isEqualTo(withdrawnAt);
        assertThat(allowed(after)).isEmpty();
    }

    /** Once the person posted the copy again, an admin's later withdrawal is the admin's alone (G25). */
    @Test
    void shouldReadNoneWhenAnAdminWithdrawsAfterThePersonPostedAgain() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), developerId);
        withdraw(onWork, AT.plusSeconds(180), secondAccount());

        assertHidden(read(page), "NONE");
    }

    /** An admin's withdrawal before the person's stands under it, so a restore would undo the admin's too (G25). */
    @Test
    void shouldOfferNoPostExactWhenAnAdminWithdrewBeforeThePerson() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), secondAccount());
        withdraw(onWork, AT.plusSeconds(120), developerId);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
        assertThat(allowed(card)).isEmpty();
    }

    /** An admin's withdrawal that a restore undid stands under no later one, so the person may undo their own (G25). */
    @Test
    void shouldOfferPostExactWhenAnAdminsWithdrawalWasRestoredBeforeThePersonWithdrew() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        long admin = secondAccount();
        withdraw(onWork, AT.plusSeconds(60), admin);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), admin);
        withdraw(onWork, AT.plusSeconds(180), developerId);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card)).containsExactly("POST_EXACT");
    }

    /** A restore leaves a copy on a result marked incorrect off the work, so it is not offered for one (G22). */
    @Test
    void shouldOfferNoPostExactWhenTheOnlyRetractedCopyRestsOnAnIncorrectResult() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        var result = negativeResult();
        bind(onWork, result);
        markIncorrect(result.getId());
        withdraw(onWork, AT.plusSeconds(60), developerId);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card)).isEmpty();
    }

    /** A restore puts back only a retracted copy. A copy whose write is unknown is in the words, not restorable. */
    @Test
    void shouldOfferNoPostExactWithoutARetractedCopy() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card)).isEmpty();
    }

    /** A copy whose write is unknown may be on the work, so the withdrawn words keep it (F8). */
    @Test
    void shouldKeepACopyWhoseWriteIsUnknownInTheWithdrawnWords() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);

        var notes = read(page).path("words").path("notes");

        assertThat(notes.size()).isEqualTo(1);
        assertThat(notes.get(0).path("kind").asString()).isEqualTo("LINE_NOTE");
    }

    /** A restore that failed for good, such as one of a copy that the provider no longer has, is not offered (G22). */
    @Test
    void shouldOfferNoPostExactWhenTheRestoreCannotSucceed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        removal(summary, null, "The provider copy no longer exists, so it stays retracted.");

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(allowed(card)).isEmpty();
    }

    /** A restore that failed for now may still succeed, so it is offered again (G22). */
    @Test
    void shouldOfferPostExactAgainWhenTheRestoreMayStillSucceed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), developerId);
        removal(summary, "TRANSIENT", "Provider correction is not confirmed.");

        assertThat(allowed(read(page))).containsExactly("POST_EXACT");
    }

    /** A posted copy without a receipt has nothing that a retraction can find, so it is not offered again (G22). */
    @Test
    void shouldOfferNoWithdrawalAgainForAPostedCopyWithoutAReceipt() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        jdbc.update(
                "UPDATE feedback_copy SET state='POSTED', posted_at=? WHERE id=?", Timestamp.from(AT), summary.getId());
        withdraw(onWork, AT.plusSeconds(60), developerId);
        removal(summary, "TRANSIENT", "Provider correction is not confirmed.");

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(allowed(card)).isEmpty();
    }

    /** The card that confirmed a command reads it after an edit replaced the copy it acted on (OPUS-V6288 N5). */
    @Test
    void shouldReadACommandFromItsCardAfterAnEditReplacedItsCopy() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        UUID operationId = openCommand(page, onWork);
        jdbc.update("UPDATE feedback SET state='REPLACED' WHERE id=?", onWork.getId());
        edit(onWork, FeedbackState.DELIVERED, AT.plusSeconds(60));

        String body = client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + page.getId()
                        + "/card/commands/" + operationId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(mapper.readTree(Objects.requireNonNull(body))
                        .path("operationId")
                        .asString())
                .isEqualTo(operationId.toString());
    }

    @Test
    void shouldReadWithdrawnByThePersonWithTheWithdrawnWords() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.FILE_NOTE, 2, FeedbackCopyState.RETRACTED);
        Instant withdrawnAt = AT.plusSeconds(60);
        withdraw(onWork, withdrawnAt, developerId);

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder(
                        "copyState", "item", "revision", "allowedCommands", "words", "withdrawnAt", "withdrawnBy");
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(Instant.parse(card.path("withdrawnAt").asString())).isEqualTo(withdrawnAt);
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
        assertWords(card.path("words"));
        assertThat(allowed(card)).containsExactly("POST_EXACT");
    }

    /** An admin is a real account other than the person (F1); the card shows neither the decision nor the words. */
    @Test
    void shouldReadNoneWhenAnAdminWithdrewTheCopy() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        withdraw(onWork, AT.plusSeconds(60), secondAccount());

        assertHidden(read(page), "NONE");
    }

    /** A restore of retracted copies posts while its send runs, since the later of its queue time and decision (G11). */
    @Test
    void shouldReadPostingWhileARestoreOfRetractedCopiesRuns() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), secondAccount());
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        Instant queued = sendQueue
                .current(workspace.getId(), onWork.getId())
                .orElseThrow()
                .getCreatedAt();

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands", "startedAt");
        assertThat(card.path("copyState").asString()).isEqualTo("POSTING");
        // Not the retracted copy's own first write at AT: the restore states only its own time.
        assertThat(Instant.parse(card.path("startedAt").asString()))
                .isEqualTo(queued)
                .isNotEqualTo(AT);
    }

    /**
     * The person withdrew, and an admin restored while the retraction's send still ran. No send is queued for the
     * restore, so the card states the restore's own time, not the time that the retraction was queued (G11).
     */
    @Test
    void shouldDateARestoreByItsDecisionWhenAnEarlierSendTakesItOver() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        Instant queued = sendQueue
                .current(workspace.getId(), onWork.getId())
                .orElseThrow()
                .getCreatedAt();
        Instant restoredAt = queued.plusSeconds(60);
        decide(onWork, FeedbackDecisionAction.RESTORE, restoredAt, secondAccount());

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTING");
        assertThat(Instant.parse(card.path("startedAt").asString())).isEqualTo(restoredAt);
    }

    /** The page reads the sends of all its cards at once, without reading the other sends of the workspace. */
    @Test
    void shouldReadTheNewestSendOfEachCardThroughTheKeyPrefixIndex() {
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        var newest = sendQueue.current(workspace.getId(), onWork.getId()).orElseThrow();
        // On a few rows every index of the workspace costs the same, and the planner may take any of them.
        var schemaOwner = PostgreSQLTestContainer.ownerJdbc();
        schemaOwner.update("""
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state,
                                          payload, attempts, max_attempts, lease_epoch, next_attempt_at,
                                          created_at, updated_at)
                SELECT gen_random_uuid(), ?, 'EMAIL', 'other:' || n, 'other:' || n, 'other:' || n, 'ADMITTED',
                       '{}'::jsonb, 0, 3, 0, now() + interval '1 day', now(), now()
                  FROM generate_series(1, 2000) n
                """, workspace.getId());
        schemaOwner.execute("ANALYZE agent_action");

        var read =
                reads.measure(() -> sendQueue.current(workspace.getId(), List.of(onWork.getId(), UUID.randomUUID())));

        assertThat(read.value()).containsOnlyKeys(onWork.getId());
        assertThat(read.value().get(onWork.getId())).usingRecursiveComparison().isEqualTo(newest);
        // The key bounds must narrow the index read: a plan that reads the workspace's rows and filters them uses
        // the same index.
        assertThat(plans.indexScans(read.sql())).singleElement().satisfies(scan -> {
            assertThat(scan.index()).isEqualTo("idx_agent_action_key_prefix");
            assertThat(scan.condition())
                    .contains("workspace_id", "idempotency_key)::text >=", "idempotency_key)::text <");
        });
    }

    /** A send that retracts a copy whose result is marked incorrect restores nothing (G11). */
    @Test
    void shouldReadNoneWhileASendRetractsACopyWhoseResultIsMarkedIncorrect() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        var result = negativeResult();
        bind(onWork, result);
        markIncorrect(result.getId());
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);

        assertHidden(read(page), "NONE");
    }

    /**
     * A send retracts a summary whose result is marked incorrect. A line note of another result never posted, so the
     * send restores nothing (G11).
     */
    @Test
    void shouldReadNoneWhenOnlyACopyThatNeverPostedRestsOnACorrectResult() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.FAILED);
        var incorrect = negativeResult();
        var correct = negativeResult();
        trace(onWork, Map.of("SUMMARY:0", incorrect.getId(), "LINE_NOTE:1", correct.getId()));
        markIncorrect(incorrect.getId());
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);

        assertHidden(read(page), "NONE");
    }

    /** A restore send that ended with the copy still retracted does not post on: the withdrawal stands (F2). */
    @Test
    void shouldReadThePersonsWithdrawalAfterARestoreSendEnded() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), secondAccount());
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.DONE);

        assertThat(read(page).path("copyState").asString()).isEqualTo("WITHDRAWN");
    }

    /** After a restore ended with every copy still retracted, the person's withdrawal that it undid stands (F2). */
    @Test
    void shouldReadThePersonsWithdrawalAfterARestorePostedNothing() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        Instant withdrawnAt = AT.plusSeconds(60);
        withdraw(onWork, withdrawnAt, developerId);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), secondAccount());

        var card = read(page);

        assertThat(fields(card))
                .containsExactlyInAnyOrder(
                        "copyState", "item", "revision", "allowedCommands", "words", "withdrawnAt", "withdrawnBy");
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(Instant.parse(card.path("withdrawnAt").asString())).isEqualTo(withdrawnAt);
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
    }

    @Test
    void shouldReadNoneAfterARestoreOfAnAdminsWithdrawalPostedNothing() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        long admin = secondAccount();
        withdraw(onWork, AT.plusSeconds(60), admin);
        decide(onWork, FeedbackDecisionAction.RESTORE, AT.plusSeconds(120), admin);

        assertHidden(read(page), "NONE");
    }

    @Test
    void shouldReadDeadlinePassedWithTheKeptWords() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.WITHHELD, FeedbackStopReason.DEADLINE_PASSED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WITHHELD);
        copy(onWork, FeedbackCopyKind.FILE_NOTE, 2, FeedbackCopyState.WITHHELD);

        var card = read(page);

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands", "words");
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertWords(card.path("words"));
        assertThat(allowed(card)).containsExactly("POST_EXACT");
    }

    /** The words show only the copies that {@code POST_EXACT} posts, so a note on an incorrect result is left out. */
    @Test
    void shouldLeaveOutOfTheDeadlinePassedWordsANoteOnAResultMarkedIncorrect() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.WITHHELD, FeedbackStopReason.DEADLINE_PASSED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WITHHELD);
        var correct = negativeResult();
        var incorrect = negativeResult();
        trace(onWork, Map.of("SUMMARY:0", correct.getId(), "LINE_NOTE:1", incorrect.getId()));
        markIncorrect(incorrect.getId());

        var words = read(page).path("words");

        assertThat(words.path("summary").asString()).isEqualTo(WORDS);
        assertThat(words.path("notes").size()).isZero();
    }

    @Test
    void shouldLeaveOutTheSummaryOfStagedWordsWithoutOne() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = save(onWorkRow(reviewId, FeedbackState.READY, null).body(null));
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 0, FeedbackCopyState.PLANNED);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertNotesOnly(card.path("words"));
    }

    @Test
    void shouldLeaveOutTheSummaryOfWithdrawnWordsWithoutOne() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = save(
                onWorkRow(reviewId, FeedbackState.DELIVERED, null).body(null).deliveredAt(AT));
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 0, FeedbackCopyState.RETRACTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertNotesOnly(card.path("words"));
    }

    @Test
    void shouldLeaveOutTheSummaryOfDeadlinePassedWordsWithoutOne() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = save(onWorkRow(reviewId, FeedbackState.WITHHELD, FeedbackStopReason.DEADLINE_PASSED)
                .body(null));
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 0, FeedbackCopyState.WITHHELD);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertNotesOnly(card.path("words"));
    }

    /** Approve first ended: a stored draft that waited for approval, or that an admin rejected, states no copy. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackState.class,
            names = {"AWAITING_APPROVAL", "REJECTED"})
    void shouldReadNoneForAStoredApprovalState(FeedbackState state) {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, state, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);

        assertHidden(read(page), "NONE");
    }

    @Test
    void shouldReadNoneWhenThePersonSuppressedTheFeedback() {
        assertWithheldHidden(FeedbackStopReason.PERSON_SUPPRESSED);
    }

    @Test
    void shouldReadNoneWhenAPolicyWithheldTheCopy() {
        assertWithheldHidden(FeedbackStopReason.FEEDBACK_OFF);
    }

    @Test
    void shouldReadWithheldWithAReasonThePersonCanActOn() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.WITHHELD, FeedbackStopReason.PUBLIC_HISTORY_CHANGED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);

        assertWithheld(read(page), "PUBLIC_HISTORY_CHANGED");
    }

    @Test
    void shouldReadWithheldWhenCompositionWithheldTheCopyUnderItsOwnId() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        save(row(
                        FeedbackIds.withheld(
                                workspace.getId(),
                                reviewId,
                                developerId,
                                FeedbackDestination.ON_WORK,
                                UUID.randomUUID()),
                        reviewId,
                        FeedbackDestination.ON_WORK,
                        FeedbackState.WITHHELD,
                        FeedbackStopReason.COMPOSER_WITHHELD)
                .body(null));

        assertWithheld(read(page), "COMPOSER_WITHHELD");
    }

    /** A newer withholding for a hidden reason does not mask one that the person can act on (F4). */
    @Test
    void shouldReadTheWithholdingThePersonCanActOnBeforeANewerHiddenOne() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        save(withheldRow(FeedbackStopReason.COMPOSER_WITHHELD).createdAt(AT));
        save(withheldRow(FeedbackStopReason.PERSON_SUPPRESSED).createdAt(AT.plusSeconds(60)));

        assertWithheld(read(page), "COMPOSER_WITHHELD");
    }

    @Test
    void shouldReadDeliveryFailedWhenReadbackProvedTheCopyAbsent() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.FAILED, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.FAILED);

        assertWithheld(read(page), "DELIVERY_FAILED");
    }

    /** The row shape that main's {@code MonotoneCopyTest} leaves when a newer send supersedes a copy (§ 11 G6). */
    @Test
    void shouldReadNoneForACopyReplacedBeforeItsFirstWriteWithoutANewerFeedback() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var replaced = onWork(reviewId, FeedbackState.REPLACED, null, null);
        copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);

        assertHidden(read(page), "NONE");
    }

    @Test
    void shouldReadTheNewerFeedbackThatReplacedACopyBeforeItsFirstWrite() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var replaced = onWork(reviewId, FeedbackState.REPLACED, null, null);
        copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        UUID newerReview = review();
        var newer = save(onWorkRow(newerReview, FeedbackState.READY, null).createdAt(AT.plusSeconds(60)));
        generation(copy(newer, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 2);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(card.path("words").path("summary").asString()).isEqualTo(WORDS);
    }

    /** The send decides which copy superseded which, not which review is newer (F6). */
    @Test
    void shouldReadTheOlderReviewsCopyWhenItsSendSupersededANewerReviews() {
        UUID newerReview = review();
        var page = page(newerReview, FeedbackState.DELIVERED, AT);
        var replaced = save(onWorkRow(newerReview, FeedbackState.REPLACED, null).createdAt(AT.plusSeconds(60)));
        copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        var older = save(onWorkRow(reviewId, FeedbackState.READY, null).body("The older words."));
        generation(copy(older, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 2);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(card.path("words").path("summary").asString()).isEqualTo("The older words.");
    }

    /**
     * The copies of one replaced row carry two generations: a withheld sibling keeps the earlier one. The walk starts
     * from the highest, so it does not go back to a replaced row in between, and it ends (OPUS-V6275 N1).
     */
    @Test
    void shouldEndTheWalkWhenTheCopiesOfAReplacedRowCarryTwoGenerations() {
        UUID between = review();
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var replaced = save(onWorkRow(reviewId, FeedbackState.REPLACED, null).createdAt(AT.plusSeconds(60)));
        // The withheld copy keeps generation 1 of its test marker; only a planned copy takes a new marker.
        copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        generation(copy(replaced, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED), 3);
        // A posted copy in between: a walk that started from the lower generation would read it.
        var middle = save(onWorkRow(between, FeedbackState.DELIVERED, null).deliveredAt(AT));
        copy(middle, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED, AT, 2);
        // The send that superseded both belongs to a team review, which the person does not read.
        var team = save(onWorkRow(teamReview(), FeedbackState.READY, null));
        generation(copy(team, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 4);

        assertHidden(read(page), "NONE");
    }

    /** Of two rows above the replaced row's generation, the card reads the one with the highest. */
    @Test
    void shouldReadTheHighestGenerationThatSupersededAReplacedCopy() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var replaced = onWork(reviewId, FeedbackState.REPLACED, null, null);
        copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        var lower = save(onWorkRow(review(), FeedbackState.READY, null).body("The earlier words."));
        generation(copy(lower, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 2);
        var higher = save(onWorkRow(review(), FeedbackState.READY, null).body("The newest words."));
        generation(copy(higher, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 3);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(card.path("words").path("summary").asString()).isEqualTo("The newest words.");
    }

    /** An edit whose superseding row is the row it edits leads back; the walk ends without a copy. */
    @Test
    void shouldEndTheWalkWhenAnEditLeadsBackToTheRowItEdits() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var edited = onWork(reviewId, FeedbackState.REPLACED, null, null);
        generation(copy(edited, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 3);
        var edit = edit(edited, FeedbackState.REPLACED, AT.plus(Duration.ofHours(1)));
        copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        // A walk that never ends never answers: the bound fails the test instead. Its thread takes the user along.
        var user = SecurityContextHolder.getContext();

        var card = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            SecurityContextHolder.setContext(user);
            return read(page);
        });

        assertHidden(card, "NONE");
    }

    /** A replaced row without an edit that still has a posted copy is the card's row (F7). */
    @Test
    void shouldReadAReplacedCopyThatIsStillOnTheWorkAsPosted() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var replaced = onWork(reviewId, FeedbackState.REPLACED, null, AT);
        var summary = copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        UUID newerReview = review();
        var newer = save(onWorkRow(newerReview, FeedbackState.READY, null).createdAt(AT.plusSeconds(60)));
        generation(copy(newer, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 2);

        var card = read(page);
        assertPosted(card, AT, summary);
        assertThat(allowed(card)).isEmpty();
    }

    /** A repair chain of two edits reads the second (F7). */
    @Test
    void shouldFollowARepairChainToItsNewestEdit() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.REPLACED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var first = edit(onWork, FeedbackState.REPLACED, AT.plus(Duration.ofHours(1)));
        copy(first, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        Instant secondAt = AT.plus(Duration.ofHours(2));
        var second = edit(first, FeedbackState.DELIVERED, secondAt);
        var edited = copy(second, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);

        assertPosted(read(page), secondAt, edited);
    }

    /** A finished send is not a running one (F7): an unconfirmed copy then reads back failed. */
    @Test
    void shouldReadReadbackFailedAfterTheSendFinished() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        sendQueue.queue(onWork, FeedbackSendAction.POST, FeedbackSendState.PENDING);
        sendQueue.queue(onWork, FeedbackSendAction.POST, FeedbackSendState.DONE);

        assertThat(read(page).path("copyState").asString()).isEqualTo("READBACK_FAILED");
    }

    /** A finished send keeps no deadline for the card (F7). */
    @Test
    void shouldReadStagedWithoutTheDeadlineOfAFinishedSend() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        sendQueue.queueBySeal(onWork, AT.plus(Duration.ofHours(2)));
        sendQueue.queue(onWork, FeedbackSendAction.POST, FeedbackSendState.DONE);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(card.path("deadlineAt").isMissingNode()).isTrue();
    }

    /** A ready copy whose write started posts, from its earliest write (F7). */
    @Test
    void shouldReadPostingFromTheEarliestWriteOfAReadyCopy() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED, AT.plusSeconds(60));
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.WRITE_STARTED);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTING");
        assertThat(Instant.parse(card.path("startedAt").asString())).isEqualTo(AT);
    }

    private Feedback.FeedbackBuilder withheldRow(FeedbackStopReason reason) {
        return row(
                        FeedbackIds.withheld(
                                workspace.getId(),
                                reviewId,
                                developerId,
                                FeedbackDestination.ON_WORK,
                                UUID.randomUUID()),
                        reviewId,
                        FeedbackDestination.ON_WORK,
                        FeedbackState.WITHHELD,
                        reason)
                .body(null);
    }

    private Feedback edit(Feedback target, FeedbackState state, Instant editedAt) {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(state)
                .body(WORDS)
                .composition(JsonNodeFactory.instance
                        .objectNode()
                        .put("editOf", target.getId().toString()))
                .replacesId(target.getId())
                .createdAt(editedAt)
                .deliveredAt(editedAt)
                .build());
    }

    /** The edit of {@code target} that a later review made: it has the row of that review. */
    private Feedback laterEdit(UUID later, FeedbackState state, Feedback target) {
        return save(onWorkRow(later, state, null)
                .composition(JsonNodeFactory.instance
                        .objectNode()
                        .put("editOf", target.getId().toString()))
                .replacesId(target.getId()));
    }

    /** Marks a copy as planned by the send of {@code generation} in the test's copy lane, before it writes. */
    private void generation(FeedbackCopy copy, int generation) {
        jdbc.update(
                "UPDATE feedback_copy SET write_marker=? WHERE id=?", marker(copy.getId(), generation), copy.getId());
    }

    /**
     * The marker of a copy on the fixture's work that the send of {@code generation} planned; generation 1 is the test
     * markers' own.
     */
    private String marker(UUID copyId, int generation) {
        return DeliveryKeys.workMarker(
                DeliveryKeys.copyLane(1, "github:123#" + itemId, 1, "package"),
                generation,
                FeedbackTestMarkers.key(copyId.toString()),
                "summary");
    }

    private UUID teamReview() {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id,workspace_id,name,created_at) VALUES (?,?,'Cups',now())",
                team,
                workspace.getId());
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,"
                        + "version_kind,audience,audience_team_id)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'SUBMITTED_VERSION','TEAM',?)",
                id,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT),
                team);
        return id;
    }

    /** A command that the person confirmed on the card and that has not settled. */
    private UUID openCommand(Feedback page, Feedback onWork) {
        UUID operationId = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO card_command(operation_id,workspace_id,feedback_id,copy_feedback_id,command,state,confirmed_at)"
                                + " VALUES (?,?,?,?,'WITHDRAW','PENDING',now())",
                        operationId,
                        workspace.getId(),
                        page.getId(),
                        onWork.getId());
        return operationId;
    }

    private long secondAccount() {
        return Objects.requireNonNull(persistAccount("Second admin").getId());
    }

    private void assertWithheldHidden(FeedbackStopReason reason) {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.WITHHELD, reason, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);

        assertHidden(read(page), "NONE");
    }

    private void assertHidden(JsonNode card, String copyState) {
        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands");
        assertThat(card.path("copyState").asString()).isEqualTo(copyState);
    }

    private void assertWithheld(JsonNode card, String reason) {
        assertThat(fields(card))
                .containsExactlyInAnyOrder("copyState", "item", "revision", "allowedCommands", "reason");
        assertThat(card.path("copyState").asString()).isEqualTo("WITHHELD");
        assertThat(card.path("reason").asString()).isEqualTo(reason);
    }

    private void assertNotesOnly(JsonNode words) {
        assertThat(fields(words)).containsExactly("notes");
        assertThat(words.path("notes").size()).isEqualTo(1);
    }

    private void assertPosted(JsonNode card, Instant postedAt, FeedbackCopy copy) {
        assertThat(fields(card))
                .containsExactlyInAnyOrder(
                        "copyState", "item", "revision", "allowedCommands", "postedAt", "copies", "problems");
        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(Instant.parse(card.path("postedAt").asString())).isEqualTo(postedAt);
        assertThat(card.path("copies").size()).isEqualTo(1);
        var ref = card.path("copies").get(0);
        assertThat(ref.path("id").asString()).isEqualTo(copy.getId().toString());
        assertThat(ref.path("kind").asString()).isEqualTo("SUMMARY");
        assertThat(ref.path("postedAt").isMissingNode()).isFalse();
    }

    private void assertWords(JsonNode words) {
        assertThat(words.path("summary").asString()).isEqualTo(WORDS);
        assertThat(words.path("notes").size()).isEqualTo(2);
        var line = words.path("notes").get(0);
        assertThat(line.path("kind").asString()).isEqualTo("LINE_NOTE");
        assertThat(line.path("path").asString()).isEqualTo("src/A.java");
        assertThat(line.path("startLine").asInt()).isEqualTo(3);
        assertThat(line.path("endLine").asInt()).isEqualTo(4);
        assertThat(line.path("side").asString()).isEqualTo("NEW");
        assertThat(line.path("body").asString()).isEqualTo("Cover this branch.");
        var file = words.path("notes").get(1);
        assertThat(fields(file)).containsExactlyInAnyOrder("kind", "path", "body");
        assertThat(file.path("kind").asString()).isEqualTo("FILE_NOTE");
        assertThat(file.path("body").asString()).isEqualTo("Cover this file.");
    }

    private void assertStatedProblem(JsonNode problems, UUID resultId) {
        UUID problemId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM problem WHERE result_id=?", UUID.class, resultId));
        assertThat(problems.size()).isEqualTo(1);
        assertThat(fields(problems.get(0))).containsExactlyInAnyOrder("problemId", "label");
        assertThat(problems.get(0).path("problemId").asString()).isEqualTo(problemId.toString());
        assertThat(problems.get(0).path("label").asString()).isEqualTo("Cover the failure case.");
    }

    /** The source ID of the next other work; the fixture's own work has 42. */
    private long nextSourceId = 43;

    /**
     * A card on work of its own, whose copy a newer send replaced before its first write. Cards on one work would share
     * the one copy, and only one of them reads it.
     */
    private UUID replacedThenStaged() {
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',?,?)"
                        + " RETURNING id",
                Long.class,
                workspace.getId(),
                nextSourceId++,
                Timestamp.from(AT))));
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var replaced = onWork(reviewId, FeedbackState.REPLACED, null, null);
        copy(replaced, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        var newer = save(onWorkRow(review(), FeedbackState.READY, null));
        generation(copy(newer, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 2);
        return page.getId();
    }

    /** The practice page's summary states what the card does: its state and a staged copy's deadline. */
    private void assertSummary(Feedback page, JsonNode card) {
        var summary = Objects.requireNonNull(cards.copies(workspace.getId(), developerId, List.of(page.getId()), false)
                .summaries()
                .get(page.getId()));
        assertThat(summary.state().name()).isEqualTo(card.path("copyState").asString());
        var deadline = card.path("deadlineAt");
        assertThat(summary.deadline()).isEqualTo(deadline.isMissingNode() ? null : Instant.parse(deadline.asString()));
    }

    /** The card of a practice-page feedback; no field of it, at any depth, is null. */
    private JsonNode read(Feedback page) {
        String body = client.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + page.getId() + "/card")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        var card = mapper.readTree(Objects.requireNonNull(body));
        assertNoNull(card);
        assertThat(card.path("revision").asString()).matches("[0-9a-f]{64}");
        // Only a posted copy, the person's withdrawal and a missed deadline allow a command (§ 4.3).
        if (!Set.of("POSTED", "WITHDRAWN", "DEADLINE_PASSED")
                .contains(card.path("copyState").asString()))
            assertThat(allowed(card)).isEmpty();
        assertSummary(page, card);
        return card;
    }

    private static List<String> allowed(JsonNode card) {
        var allowed = new ArrayList<String>();
        card.path("allowedCommands").forEach(command -> allowed.add(command.asString()));
        return allowed;
    }

    private static void assertNoNull(JsonNode node) {
        assertThat(node.isNull()).isFalse();
        for (JsonNode child : node) assertNoNull(child);
    }

    private Set<String> fields(JsonNode node) {
        Map<String, Object> map = mapper.convertValue(node, new TypeReference<>() {});
        return map.keySet();
    }

    private UUID review() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                id,
                workspace.getId(),
                itemId,
                Timestamp.from(AT),
                Timestamp.from(AT));
        return id;
    }

    /**
     * A practice-page feedback with a result the page shows as its evidence, so its card is a full card: it shows the
     * words and problems of its copy. A practice-page feedback names no item in production: its review does (§ 11 G9).
     */
    private Feedback page(UUID review, FeedbackState state, @Nullable Instant deliveredAt) {
        var page = copyOnlyPage(review, state, deliveredAt);
        bind(page, negativeResult());
        return page;
    }

    /** A practice-page feedback without evidence the page shows, so its card is copy-only. */
    private Feedback copyOnlyPage(UUID review, FeedbackState state, @Nullable Instant deliveredAt) {
        return save(row(UUID.randomUUID(), review, FeedbackDestination.PRACTICE_PAGE, state, null)
                .itemId(null)
                .deliveredAt(deliveredAt));
    }

    private Feedback onWork(
            UUID review, FeedbackState state, @Nullable FeedbackStopReason reason, @Nullable Instant deliveredAt) {
        return save(onWorkRow(review, state, reason).deliveredAt(deliveredAt));
    }

    private Feedback.FeedbackBuilder onWorkRow(UUID review, FeedbackState state, @Nullable FeedbackStopReason reason) {
        return row(
                FeedbackIds.onWork(workspace.getId(), review, developerId),
                review,
                FeedbackDestination.ON_WORK,
                state,
                reason);
    }

    private Feedback.FeedbackBuilder row(
            UUID id,
            UUID review,
            FeedbackDestination destination,
            FeedbackState state,
            @Nullable FeedbackStopReason reason) {
        return Feedback.builder()
                .id(id)
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemId(itemId)
                .developerId(developerId)
                .destination(destination)
                .state(state)
                .stopReason(reason)
                .body(WORDS)
                .createdAt(AT);
    }

    private Feedback save(Feedback.FeedbackBuilder row) {
        return feedback.saveAndFlush(row.build());
    }

    private FeedbackCopy copy(Feedback parent, FeedbackCopyKind kind, int position, FeedbackCopyState state) {
        return copy(parent, kind, position, state, AT);
    }

    /** A copy whose write, if it has one, started at {@code startedAt}: the fence is immutable once written. */
    private FeedbackCopy copy(
            Feedback parent, FeedbackCopyKind kind, int position, FeedbackCopyState state, Instant startedAt) {
        return copy(parent, kind, position, state, startedAt, 1);
    }

    /** A written copy keeps its marker, so a copy of a later send is saved with its generation. */
    private FeedbackCopy copy(
            Feedback parent,
            FeedbackCopyKind kind,
            int position,
            FeedbackCopyState state,
            Instant startedAt,
            int generation) {
        UUID id = FeedbackIds.copy(parent.getId(), kind, position);
        boolean fenced = state != FeedbackCopyState.PLANNED && state != FeedbackCopyState.WITHHELD;
        boolean shown = state == FeedbackCopyState.POSTED || state == FeedbackCopyState.RETRACTED;
        var copy = FeedbackCopy.builder()
                .id(id)
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .kind(kind)
                .position(position)
                .state(state)
                .stopReason(state == FeedbackCopyState.WITHHELD ? parent.getStopReason() : null)
                .writeKey(id.toString())
                .writeMarker(marker(id, generation))
                .writeStartedAt(fenced ? startedAt : null)
                .externalRef(shown ? "copy-" + id : null)
                .postedAt(shown ? AT : null)
                .createdAt(AT);
        switch (kind) {
            case LINE_NOTE ->
                copy.body("Cover this branch.")
                        .path("src/A.java")
                        .startLine(3)
                        .endLine(4)
                        .side(CitationSide.NEW);
            case FILE_NOTE -> copy.body("Cover this file.").path("src/A.java");
            case SUMMARY, CHAT_TURN -> {}
        }
        return copies.saveAndFlush(copy.build());
    }

    /** Records the error of a retraction on a posted copy, as a correction does. */
    private void removal(FeedbackCopy copy, @Nullable String readback, String error) {
        jdbc.update("UPDATE feedback_copy SET readback=?, last_error=? WHERE id=?", readback, error, copy.getId());
    }

    private void withdraw(Feedback row, Instant decidedAt, long actor) {
        decide(row, FeedbackDecisionAction.WITHDRAW, decidedAt, actor);
    }

    private void decide(Feedback row, FeedbackDecisionAction action, Instant decidedAt, long actor) {
        decisions.saveAndFlush(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(row.getId())
                .action(action)
                .actorAccountId(actor)
                .reason("The wording is wrong.")
                .decidedAt(decidedAt)
                .build());
    }
}
