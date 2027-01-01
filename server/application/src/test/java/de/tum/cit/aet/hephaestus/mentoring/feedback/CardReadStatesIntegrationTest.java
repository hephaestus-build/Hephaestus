package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentoring.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.CopyEditState;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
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
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * One real card for each copy state that MB-CMD-1 reaches (CARD-COMMANDS § 12) but {@code UPDATED_LATER}, which {@link
 * CardOfReplacedFeedbackIntegrationTest} has, and what needs the rows: which copy a card reads, its edits and its problems.
 * {@link FeedbackCardFactsTest} has the rules on the state and the words.
 */
@WithAdminUser
class CardReadStatesIntegrationTest extends AbstractFeedbackIntegrationTest {

    private static final String WORDS = "Add a focused regression test.";

    @Autowired
    ApplicationContext context;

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
    CheckVisibilityPolicy checkVisibility;

    /**
     * Evidence authorization has its own tests. A fixture check has no capture custody and its item no repository, so
     * the real policy shows none of it. Here the page shows each check it reads, so a card on evidence is a full card.
     * Every other check of the policy stays real.
     */
    @BeforeEach
    void showTheEvidence() {
        doAnswer(call -> call.<Collection<CheckFacts>>getArgument(1).stream()
                        .map(CheckFacts::id)
                        .collect(Collectors.toSet()))
                .when(checkVisibility)
                .permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class));
    }

    @Test
    void shouldShowACommandOnlyInTheWorkspaceOfItsFeedback() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var copy = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var id = endedCommand(page, copy);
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

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item");
        assertThat(card.path("copyState").asString()).isEqualTo("NONE");
        assertThat(card.path("item").path("id").asString()).isEqualTo(Long.toString(itemId));
        var after =
                feedback.findByIdAndWorkspaceId(page.getId(), workspace.getId()).orElseThrow();
        assertThat(after.getState()).isEqualTo(FeedbackState.READY);
        assertThat(after.getDeliveredAt()).isNull();
    }

    @Test
    void shouldReadStagedWithItsWordsProblemsAndTheSendsDeadline() {
        var check = negativeCheck();
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.FILE_NOTE, 2, FeedbackCopyState.PLANNED);
        bind(onWork, check);
        Instant deadline = AT.plus(Duration.ofHours(2));
        queueWithDeadline(onWork, deadline);

        var card = read(page);

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "deadlineAt", "words", "problems");
        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(Instant.parse(card.path("deadlineAt").asString())).isEqualTo(deadline);
        assertWords(card.path("words"));
        assertStatedProblem(card.path("problems"), check.getId());
    }

    /** The item of these fixtures has no repository, so nobody may open it. */
    @Test
    void shouldHideTheQuotesInTheWordsOfAStagedCopyFromAPersonWhoCannotOpenTheirSource() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        bind(onWork, negativeCheck());
        String quoted = "Close the reader.\n\n```java\nopen(path);\n```";
        jdbc.update("UPDATE feedback SET body=? WHERE id=?", quoted, onWork.getId());
        jdbc.update("UPDATE feedback_copy SET body=? WHERE feedback_id=? AND kind='LINE_NOTE'", quoted, onWork.getId());
        queueWithDeadline(onWork, AT.plus(Duration.ofHours(2)));

        var words = read(page).path("words");

        assertThat(List.of(
                        words.path("summary").asString(),
                        words.path("notes").path(0).path("body").asString()))
                .allSatisfy(
                        text -> assertThat(text).startsWith("Close the reader.").doesNotContain("open(path)"));
    }

    /** The same staged copy as above, on a card whose evidence the page does not show: the card shows no words. */
    @Test
    void shouldReadStagedWithoutWordsOrProblemsOnACopyOnlyCard() {
        var check = negativeCheck();
        var page = copyOnlyPage(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.READY, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.PLANNED);
        bind(onWork, check);
        Instant deadline = AT.plus(Duration.ofHours(2));
        queueWithDeadline(onWork, deadline);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(Instant.parse(card.path("deadlineAt").asString())).isEqualTo(deadline);
        assertThat(card.path("words").path("summary").isMissingNode()).isTrue();
        assertThat(card.path("words").path("notes").isEmpty()).isTrue();
        assertThat(card.path("problems").isEmpty()).isTrue();
    }

    private void queueWithDeadline(Feedback onWork, Instant deadline) {
        EarlierFeedback.queuePost(context, onWork, deadline);
    }

    @Test
    void shouldReadPostingWhileTheSendRuns() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        sendQueue.queue(onWork, FeedbackSendAction.POST, FeedbackSendState.PENDING);

        var card = read(page);

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "startedAt", "checkable");
        assertThat(card.path("copyState").asString()).isEqualTo("POSTING");
        assertThat(card.path("checkable").asBoolean()).isFalse();
        assertThat(Instant.parse(card.path("startedAt").asString())).isEqualTo(AT);
    }

    @Test
    void shouldOfferRemovalOfALocatedFailedEdit() {
        var check = negativeCheck();
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.FAILED, null, null);
        bind(page, check);
        bind(onWork, check);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE comment_placement SET state='FAILED', edited_ref='provider:earlier', readback='UNKNOWN'
                WHERE copy_id=?
                """, summary.getId());

        assertThat(cards.copies(workspace.getId(), developerId, List.of(page.getId()), false)
                        .summaries())
                .hasEntrySatisfying(
                        page.getId(), card -> assertThat(card.removable()).isTrue());
    }

    @Test
    void shouldReadReadbackFailedAfterTheSendEndedUnconfirmed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET readback='UNKNOWN' WHERE copy_id=?", summary.getId());

        var card = read(page);

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "startedAt", "checkable");
        assertThat(card.path("copyState").asString()).isEqualTo("READBACK_FAILED");
        assertThat(card.path("checkable").asBoolean()).isTrue();
        assertThat(Instant.parse(card.path("startedAt").asString())).isEqualTo(AT);

        // A complete read did not find the comment, so there is nothing left to check.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='FAILED',readback='ABSENT' WHERE copy_id=?",
                        summary.getId());
        var notFound = read(page);
        assertThat(notFound.path("copyState").asString()).isEqualTo("READBACK_FAILED");
        assertThat(notFound.path("checkable").asBoolean()).isFalse();
    }

    @Test
    void shouldReadPostedWithItsCopiesAndProblems() {
        var check = negativeCheck();
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        bind(onWork, check);

        var card = read(page);

        assertPosted(card, AT, summary);
        assertStatedProblem(card.path("problems"), check.getId());
    }

    /** The person asked for the removal, and the card says so while it waits and after it. */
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

        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET state='RETRACTED' WHERE copy_id=?", summary.getId());
        var removed = read(page);
        assertThat(removed.path("copyState").asString()).isEqualTo("REMOVED");
    }

    /** Past approval states give the same hidden card (G7). */
    @Test
    void shouldReadTheSameHiddenCardForEachStoredApprovalState() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.AWAITING_APPROVAL, null, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED);
        var before = read(page);
        assertHidden(before, "NONE");

        jdbc.update("UPDATE feedback SET state='REJECTED' WHERE id=?", onWork.getId());

        var after = read(page);
        assertHidden(after, "NONE");
        assertThat(after).isEqualTo(before);
    }

    @Test
    void shouldReadTheSameHiddenCardAfterAnAdminWithdrew() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WITHHELD);
        var before = read(page);

        withdraw(onWork, AT.plusSeconds(60), secondAccount());

        var after = read(page);
        assertHidden(after, "NONE");
        assertThat(after).isEqualTo(before);
    }

    /** A failed row has no delivery time, so the card takes the time of its first comment. It is no edit either. */
    @Test
    void shouldReadAPartialPostAsPosted() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.FAILED, null, null);
        var summary = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.FAILED);

        assertPosted(read(page), AT, summary);
    }

    private void storeEarlierEdit(Feedback edit, FeedbackSendState state) {
        if (state == FeedbackSendState.DONE) return;
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key,
                    state, payload, max_attempts, next_attempt_at, created_at, updated_at, wanted, wanted_revision, seen)
                VALUES (uuidv7(), ?, 'WORK_COMMENT', 'EDIT', ?, ?, 'v0:' || gen_random_uuid(), 'ADMITTED',
                    '{}'::jsonb, 8, now(), now(), now(), 'PRESENT', 1, 'NOTHING')
                """,
                edit.getWorkspaceId(),
                "work-target:card-fixture:" + edit.getId(),
                "feedback:" + edit.getId() + ":fixture:EDIT");
    }

    /**
     * Until an edit of the same review is on each comment, the card reads the copy that it edits, with the links to all
     * comments. It says how far the edit is.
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
        if (other == FeedbackCopyState.PLANNED) storeEarlierEdit(edit, FeedbackSendState.PENDING);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("copies"))
                .extracting(ref -> ref.path("id").asString())
                .containsExactlyInAnyOrder(
                        summary.getId().toString(), note.getId().toString());
        assertThat(card.path("edit").asString()).isEqualTo(expected.name());
    }

    /** The card of the later review reads the row of its edit. */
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
        storeEarlierEdit(edit, FeedbackSendState.PENDING);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo("RUNNING");
        assertThat(card.path("copies"))
                .hasSize(2)
                .extracting(ref -> ref.path("id").asString())
                .contains(note.getId().toString());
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
        storeEarlierEdit(edit, send);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo(expected.name());
        assertThat(card.path("copies"))
                .extracting(ref -> ref.path("id").asString())
                .containsExactly(changed.getId().toString());
    }

    /** An edit changes comments that are on the work, so an unknown check of a write never takes them off the card. */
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

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo("PARTIAL");
        assertThat(card.path("copies"))
                .hasSize(2)
                .extracting(ref -> ref.path("id").asString())
                .contains(note.getId().toString());
    }

    @Test
    void shouldSayThatTheEditOfTheOnlyCommentIsUnconfirmed() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.POSTED);
        var edit = edit(onWork, FeedbackState.UNCONFIRMED, AT.plus(Duration.ofHours(1)));
        copy(edit, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("edit").asString()).isEqualTo("PARTIAL");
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
        storeEarlierEdit(edit, send);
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
                .itemKind("github.pull_request")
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

    @Test
    void shouldShowTheRemovalRequestWhenTheWithdrawnWriteIsUnknown() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        withdraw(onWork, AT.plusSeconds(60), developerId);

        assertThat(read(page).path("copyState").asString()).isEqualTo("REMOVAL_ASKED");
    }

    @Test
    void shouldShowTheRemovalRequestWhenTheFailedEditStillHasAnAddress() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.FAILED, null, null);
        var failed = copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.WRITE_STARTED);
        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE comment_placement SET state='FAILED', edited_ref='provider:earlier',
                    readback='UNKNOWN', seen='UNKNOWN' WHERE copy_id=?
                """, failed.getId());
        withdraw(onWork, AT.plusSeconds(60), developerId);

        assertThat(read(page).path("copyState").asString()).isEqualTo("REMOVAL_ASKED");
    }

    /** The person's withdrawal stays as the person saw it after an admin's later one (G25). */
    @Test
    void shouldKeepThePersonsWithdrawalWhenAnAdminWithdrawsLater() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        Instant withdrawnAt = AT.plusSeconds(60);
        withdraw(onWork, withdrawnAt, developerId);

        withdraw(onWork, AT.plusSeconds(120), secondAccount());

        var after = read(page);
        assertThat(after.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(after.path("withdrawnBy").asString()).isEqualTo("PERSON");
        assertThat(Instant.parse(after.path("withdrawnAt").asString())).isEqualTo(withdrawnAt);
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

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "words", "withdrawnAt", "withdrawnBy");
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(Instant.parse(card.path("withdrawnAt").asString())).isEqualTo(withdrawnAt);
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
        assertWords(card.path("words"));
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
                                          created_at, updated_at, wanted, seen)
                SELECT gen_random_uuid(), ?, 'EMAIL', 'other:' || n, 'other:' || n, 'other:' || n, 'ADMITTED',
                       '{}'::jsonb, 0, 3, 0, now() + interval '1 day', now(), now(), 'PRESENT', 'NOTHING'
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

    /**
     * A send retracts a summary whose check is marked incorrect. A line note of another check never posted, so the
     * send restores nothing (G11).
     */
    @Test
    void shouldReadNoneWhenOnlyACopyThatNeverPostedRestsOnACorrectCheck() {
        var page = page(reviewId, FeedbackState.DELIVERED, AT);
        var onWork = onWork(reviewId, FeedbackState.DELIVERED, null, AT);
        copy(onWork, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.RETRACTED);
        copy(onWork, FeedbackCopyKind.LINE_NOTE, 1, FeedbackCopyState.FAILED);
        var incorrect = negativeCheck();
        var correct = negativeCheck();
        trace(onWork, Map.of("SUMMARY:0", incorrect.getId(), "LINE_NOTE:1", correct.getId()));
        markIncorrect(incorrect.getId());
        sendQueue.queue(onWork, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);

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

        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "words");
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertWords(card.path("words"));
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
        // The send that superseded both is not posted yet.
        var newest = save(onWorkRow(review(), FeedbackState.READY, null).body("The newest words."));
        generation(copy(newest, FeedbackCopyKind.SUMMARY, 0, FeedbackCopyState.PLANNED), 4);

        var card = read(page);

        assertThat(card.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(card.path("words").path("summary").asString()).isEqualTo("The newest words.");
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
                .itemKind("github.pull_request")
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
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_marker=? WHERE copy_id=?",
                        marker(copy.getId(), generation),
                        copy.getId());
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

    /** A command that the person confirmed on the card in an earlier release. */
    private UUID endedCommand(Feedback page, Feedback onWork) {
        UUID operationId = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO card_command(operation_id,workspace_id,feedback_id,copy_feedback_id,command,state,confirmed_at,settled_at)"
                                + " VALUES (?,?,?,?,'WITHDRAW','ENDED',now(),now())",
                        operationId,
                        workspace.getId(),
                        page.getId(),
                        onWork.getId());
        return operationId;
    }

    private long secondAccount() {
        return Objects.requireNonNull(persistAccount("Second admin").getId());
    }

    private void assertHidden(JsonNode card, String copyState) {
        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item");
        assertThat(card.path("copyState").asString()).isEqualTo(copyState);
    }

    private void assertWithheld(JsonNode card, String reason) {
        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "reason");
        assertThat(card.path("copyState").asString()).isEqualTo("WITHHELD");
        assertThat(card.path("reason").asString()).isEqualTo(reason);
    }

    private void assertPosted(JsonNode card, Instant postedAt, FeedbackCopy copy) {
        assertThat(fields(card)).containsExactlyInAnyOrder("copyState", "item", "postedAt", "copies", "problems");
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

    private void assertStatedProblem(JsonNode problems, UUID checkId) {
        UUID problemId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT problem_id FROM finding WHERE check_id=?", UUID.class, checkId));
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
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        createReviewOn(WorkFixtures.supply(
                        workspace.getId(),
                        WorkFixtures.active(workspace.getId(), selectedKind),
                        selectedKind,
                        Long.toString(nextSourceId++),
                        null)
                .itemId());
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
        assertSummary(page, card);
        return card;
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
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                id,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT));
        return id;
    }

    /**
     * A practice-page feedback with a check the page shows as its evidence, so its card is a full card: it shows the
     * words and problems of its copy. A practice-page feedback names no item in production: its review does (§ 11 G9).
     */
    private Feedback page(UUID review, FeedbackState state, @Nullable Instant deliveredAt) {
        var page = copyOnlyPage(review, state, deliveredAt);
        bind(page, negativeCheck());
        return page;
    }

    /** A practice-page feedback without evidence the page shows, so its card is copy-only. */
    private Feedback copyOnlyPage(UUID review, FeedbackState state, @Nullable Instant deliveredAt) {
        return save(row(UUID.randomUUID(), review, FeedbackDestination.PRACTICE_PAGE, state, null)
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
                .itemKind(destination == FeedbackDestination.PRACTICE_PAGE ? null : "github.pull_request")
                .itemId(destination == FeedbackDestination.PRACTICE_PAGE ? null : itemId)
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
