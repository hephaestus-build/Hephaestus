package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.handler.FeedbackDraftBuilder;
import de.tum.cit.aet.hephaestus.agent.handler.composition.ComposedFeedback;
import de.tum.cit.aet.hephaestus.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.core.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.core.provenance.ProvenanceVerifier;
import de.tum.cit.aet.hephaestus.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.practices.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.practices.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.practices.model.Problem;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

class FeedbackPreparationReceiptIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    private static final String SUMMARY = "Add a focused regression test.";
    private static final String NOTE = "Cover the failure case.";
    private static final String GRADING_TEXT = "The rule uses a major severity tier.";

    @Autowired
    FeedbackContentDigest digests;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    PracticePageFeedbackService page;

    @Autowired
    ProvenanceVerifier provenance;

    @Autowired
    FeedbackPreparationStore preparations;

    @Autowired
    OnWorkFeedback onWork;

    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    // This fixture's item has no mirrored work behind it, so the real labels are empty, which is also this
    // mock's default. Only the label mapping test below names one.
    @MockitoBean
    RegisteredItemLabels itemLabels;

    @BeforeEach
    void readAsOne() {
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
    }

    @Test
    void shouldCheckTheWholePackageWithoutWritingFeedbackCopiesReceiptsOrSends() {
        var proposals = List.of(draft(true), conversation(developerId));
        var before = reviews.findById(reviewId).orElseThrow().getChecks().deepCopy();
        store.checkPackage(workspace.getId(), reviewId, proposals);
        for (var proposal : proposals) {
            assertThat(feedback.findById(proposal.id())).isEmpty();
            assertThat(sends.findById(proposal.id())).isEmpty();
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), proposal.id()))
                    .isEmpty();
        }
        assertThat(reviews.findById(reviewId).orElseThrow().getChecks()).isEqualTo(before);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var published = store.prepareAll(workspace.getId(), reviewId, proposals);
        assertThat(published.pieces()).hasSize(2);
    }

    @Test
    void shouldLeaveNoPartialDraftWhenACheckedPrivateDestinationContainsAnInvalidPiece() {
        var invalid = conversation(developerId + 1);
        assertThatThrownBy(() -> store.checkPackage(workspace.getId(), reviewId, List.of(draft(true), invalid)))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(feedback.findById(invalid.id())).isEmpty();
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
    }

    @Test
    void shouldReturnOnePersistedPreparationTimeAndCanonicalOrderedPackageDigest() {
        var receipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft(true), conversation(developerId)));
        var pieceDigests =
                receipt.pieces().stream().map(PreparedFeedback::packageDigest).toList();
        assertThat(receipt.pieces()).hasSize(2);
        assertThat(receipt.pieces())
                .allSatisfy(piece -> assertThat(piece.preparedAt()).isEqualTo(receipt.preparedAt()));
        assertThat(receipt.preparedAt()).isEqualTo(current().getCreatedAt());
        assertThat(receipt.packageDigest()).isEqualTo(digests.orderedPackageDigest(pieceDigests));
        assertThat(receipt.pieces().getFirst().packageDigest())
                .isEqualTo(digests.current(workspace.getId(), feedbackId));
        var reversed = store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId), draft(true)));
        assertThat(reversed.packageDigest()).isNotEqualTo(receipt.packageDigest());
        assertThat(reversed.preparedAt()).isAfterOrEqualTo(receipt.preparedAt());
        assertThat(reversed.pieces())
                .allSatisfy(piece -> assertThat(piece.preparedAt()).isEqualTo(reversed.preparedAt()));
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId), draft(true))))
                .isEqualTo(reversed);
        assertThat(reviews.findById(reviewId).orElseThrow().getPublicReviewAt()).isNull();
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldReturnTheSameRecordedReceiptOnReplayWithoutAnotherCopyOrSend() {
        var first = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        var second = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(second).isEqualTo(first);
        assertThat(children()).hasSize(1);
        assertThat(sends.findById(feedbackId).orElseThrow().getAttempts()).isZero();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldRollBackEveryPieceAndPreparationTimeWhenALaterPieceIsInvalid() {
        var invalid = conversation(developerId + 1);
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, List.of(draft(false), invalid)))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(feedback.findById(invalid.id())).isEmpty();
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
        assertThat(reviews.findByIdAndWorkspaceId(reviewId, workspace.getId())
                        .orElseThrow()
                        .getPublicReviewAt())
                .isNull();
        assertThat(reviews.findById(reviewId)
                        .orElseThrow()
                        .getChecks()
                        .path("feedbackPreparationReceipts")
                        .isMissingNode())
                .isTrue();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldPrepareAnEmptyPackageWithARealRecordedTime() {
        var empty = store.prepareAll(workspace.getId(), reviewId, List.of());
        assertThat(empty.pieces()).isEmpty();
        assertThat(empty.packageDigest()).isEqualTo(digests.orderedPackageDigest(List.of()));
        var review = reviews.findById(reviewId).orElseThrow();
        assertThat(review.getPublicReviewAt()).isNull();
        assertThat(review.getChecks()
                        .path("feedbackPreparationReceipts")
                        .path(empty.packageDigest())
                        .asString())
                .isEqualTo(empty.preparedAt().toString());
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of())).isEqualTo(empty);
    }

    @Test
    void shouldPreparePrivateFeedbackWithoutClaimingPublicCompletion() {
        var prepared = store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId)));
        assertThat(prepared.pieces()).hasSize(1);
        assertThat(reviews.findById(reviewId).orElseThrow().getPublicReviewAt()).isNull();
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId))))
                .isEqualTo(prepared);
    }

    @Test
    void shouldPersistTheExactBasisAndCopyBeforeQueueingThePreparedFeedback() {
        var proposal = draft(true);
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        assertThat(current().getChecks()).containsKeys(FeedbackCheckStage.COMPOSITION, FeedbackCheckStage.AUTOMATIC);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM feedback WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace.getId(),
                        feedbackId))
                .containsExactly("Add a focused regression test.");
        assertThat(jdbc.queryForList(
                        "SELECT result_id FROM feedback_basis WHERE workspace_id=? AND" + " feedback_id=?",
                        UUID.class,
                        workspace.getId(),
                        feedbackId))
                .containsExactly(supportingResult.getId());
        assertThat(children())
                .extracting(copy -> copy.getId())
                .containsExactlyElementsOf(
                        proposal.copies().stream().map(FeedbackCopyInput::id).toList());
        assertThat(sends.findById(feedbackId))
                .hasValueSatisfying(send ->
                        assertThat(send.getAction() + "|" + send.getState()).isEqualTo("POST|PENDING"));
    }

    @Test
    void shouldQueueNoSummaryWriteWhenTheReviewedItemIsAnIssue() {
        // An item's kind is immutable, so the issue is its own item with its own review.
        itemKind = "scm.issue";
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.issue',43,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT))));
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        supportingResult = negativeResult();
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getState()).isNotEqualTo(FeedbackState.READY);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children())
                .extracting(copy -> copy.getState())
                .doesNotContain(FeedbackCopyState.PLANNED, FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isZero();
    }

    /** The stored words carry a record that this instance signed, which marks exactly those words (Art. 50(2)). */
    @Test
    void shouldSignTheWordsItPreparesWithARecordThatVerifies() {
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(true)));

        String record = jdbc.queryForObject(
                "SELECT provenance FROM feedback WHERE workspace_id=? AND id=?",
                String.class,
                workspace.getId(),
                feedbackId);
        var verified = provenance.verify(Objects.requireNonNull(record)).orElseThrow();
        assertThat(verified.kind()).isEqualTo(ProvenanceRecord.Kind.FEEDBACK);
        assertThat(verified.marks("Add a focused regression test.")).isTrue();
        assertThat(verified.marks("Add an unfocused test.")).isFalse();
    }

    @Test
    void shouldRetainThePublicCompletionAndOtherChecksWhenRecordingPreparation() {
        var publicAt = AT.plusSeconds(60);
        jdbc.update(
                "UPDATE review SET"
                        + " public_review_at=?,checks=jsonb_build_object('retained',true)"
                        + " WHERE workspace_id=? AND id=?",
                Timestamp.from(publicAt),
                workspace.getId(),
                reviewId);
        var receipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        var retained = reviews.findById(reviewId).orElseThrow();
        assertThat(retained.getPublicReviewAt()).isEqualTo(publicAt);
        assertThat(retained.getChecks().path("retained").asBoolean()).isTrue();
        assertThat(retained.getChecks()
                        .path("feedbackPreparationReceipts")
                        .path(receipt.packageDigest())
                        .asString())
                .isEqualTo(receipt.preparedAt().toString());
    }

    @Test
    void shouldRequireApprovalWithoutQueueingAPostWhenTheCurrentPolicyRequiresIt() {
        when(gate.requiresApproval(any())).thenReturn(true);
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getState()).isEqualTo(FeedbackState.AWAITING_APPROVAL);
        assertThat(children()).hasSize(1);
        assertThat(sends.findById(feedbackId)).isEmpty();
    }

    @Test
    void shouldRefuseTheWholeProposalWhenOnlyTheNoteIsEmptyAfterSanitizing() {
        var draft = composedSummaryAndNote(SUMMARY, GRADING_TEXT, Optional.empty());
        var note = draft.copies().getLast();
        var before = reviews.findById(reviewId).orElseThrow().getChecks().deepCopy();

        assertEmptyCopyRefusal(() -> store.checkPackage(workspace.getId(), reviewId, List.of(draft)), note);
        assertEmptyCopyRefusal(() -> store.prepareAll(workspace.getId(), reviewId, List.of(draft)), note);

        assertThat(feedback.findById(draft.id())).isEmpty();
        assertThat(children()).isEmpty();
        assertThat(sends.findById(draft.id())).isEmpty();
        assertThat(reviews.findById(reviewId).orElseThrow().getChecks()).isEqualTo(before);
    }

    @Test
    void shouldPersistBothCopiesWhenTheirTextSurvivesSanitizing() {
        var draft = composedSummaryAndNote(SUMMARY, NOTE, Optional.empty());
        store.checkPackage(workspace.getId(), reviewId, List.of(draft));
        store.prepareAll(workspace.getId(), reviewId, List.of(draft));

        assertThat(current().getBody()).isEqualTo(SUMMARY);
        assertThat(children())
                .extracting(FeedbackCopy::getId, FeedbackCopy::getBody, FeedbackCopy::getState)
                .containsExactly(
                        tuple(draft.copies().getFirst().id(), null, FeedbackCopyState.PLANNED),
                        tuple(draft.copies().getLast().id(), NOTE, FeedbackCopyState.PLANNED));
    }

    @Test
    void shouldKeepExactSupportAndTheQuietDecisionWhenTheMixedDraftAwaitsApproval() {
        when(gate.requiresApproval(any())).thenReturn(true);
        var draft = composedSummaryAndNote(SUMMARY, NOTE, Optional.of(negativeResult()));
        store.checkPackage(workspace.getId(), reviewId, List.of(draft));
        store.prepareAll(workspace.getId(), reviewId, List.of(draft));

        assertThat(current().getState()).isEqualTo(FeedbackState.AWAITING_APPROVAL);
        var saved = reviews.findById(reviewId)
                .orElseThrow()
                .getChecks()
                .path("feedbackComposition")
                .required(draft.id().toString());
        var trace = mapper.treeToValue(saved, FeedbackCompositionTrace.class);
        assertThat(trace).isEqualTo(draft.composition());
        assertThat(trace.withheld()).singleElement().satisfies(decision -> {
            assertThat(decision.reason()).isEqualTo("ALREADY_SAID");
            assertThat(decision.witnessIds()).containsExactly("github:review-comment:7");
        });
        assertThat(children())
                .extracting(FeedbackCopy::getKind, FeedbackCopy::getPosition, FeedbackCopy::getState)
                .containsExactlyElementsOf(trace.copies().stream()
                        .map(copy -> tuple(copy.kind(), copy.position(), FeedbackCopyState.PLANNED))
                        .toList());
        assertThat(sends.findById(draft.id())).isEmpty();
    }

    @Test
    void shouldKeepTheWholePieceReasonWhenEveryCopyIsEmptyAfterSanitizing() {
        var draft = composedSummaryAndNote(GRADING_TEXT, GRADING_TEXT, Optional.empty());

        assertThatThrownBy(() -> store.checkPackage(workspace.getId(), reviewId, List.of(draft)))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(refused.getReason())
                            .isEqualTo("This package is no longer publishable: EMPTY_AFTER_SANITIZE");
                });
        assertThat(feedback.findById(draft.id())).isEmpty();

        store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.EMPTY_AFTER_SANITIZE);
        assertThat(children()).isEmpty();
        assertThat(sends.findById(draft.id())).isEmpty();
    }

    private static void assertEmptyCopyRefusal(ThrowingCallable call, FeedbackCopyInput copy) {
        assertThatThrownBy(call).isInstanceOfSatisfying(FeedbackPreparationRefusal.class, refused -> {
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(refused.reason()).isEqualTo(FeedbackPreparationRefusal.Reason.NOT_PUBLISHABLE);
            assertThat(refused.getReason())
                    .contains(
                            "EMPTY_AFTER_SANITIZE",
                            "LINE_NOTE at position 1",
                            copy.id().toString());
        });
    }

    private FeedbackDraft composedSummaryAndNote(String summary, String note, Optional<Result> quiet) {
        jdbc.update("UPDATE review SET feedback_producer = 'LEGACY' WHERE id = ?", reviewId);
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));

        var resultId = supportingResult.getId();
        var problemId = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspace.getId(), List.of(resultId))
                .getFirst()
                .getId();
        var admitted = new AdmittedResultSnapshot(
                resultId,
                snapshot(supportingResult).candidate(),
                List.of(new AdmittedProblemSnapshot(problemId, mock(ProblemCandidate.class))));
        var trace = new FeedbackCompositionTrace(
                List.of(
                        new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY, 0, support(supportingResult)),
                        new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.LINE_NOTE,
                                1,
                                List.of(new FeedbackCompositionTrace.Support(resultId, problemId)))),
                quiet.map(result -> List.of(new FeedbackCompositionTrace.QuietDecision(
                                support(result), "ALREADY_SAID", List.of("github:review-comment:7"))))
                        .orElseGet(List::of),
                null,
                null);
        var resultIds = quiet.map(row -> List.of(resultId, row.getId())).orElseGet(() -> List.of(resultId));
        var piece = new ComposedFeedback(
                FeedbackDestination.ON_WORK,
                resultIds,
                summary,
                List.of(new ComposedFeedback.Note(problemId, 0, note)),
                null,
                trace,
                null);
        return FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(resultIds, List.of(piece), true, null),
                        quiet.map(row -> List.of(admitted, snapshot(row))).orElseGet(() -> List.of(admitted)),
                        List.of(),
                        Map.of(
                                new ComposedFeedback.Anchor(problemId, 0),
                                new FeedbackAnchor("src/A.java", 10, 12, CitationSide.OLD)))
                .getFirst();
    }

    @Test
    void shouldRefuseAPieceThatWouldHoldBackOnlyTheNoteOnAnAnsweredProblem() {
        var concerns = twoProblems();
        disagreeWith(concerns.getFirst());
        var draft = twoNotes(feedbackId, concerns);

        assertConflict(() -> store.checkPackage(workspace.getId(), reviewId, List.of(draft)));
        assertConflict(() -> store.prepareAll(workspace.getId(), reviewId, List.of(draft)));
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldHoldBackTheWholePieceWhenEveryNoteRestsOnAnAnsweredProblem() {
        var concerns = twoProblems();
        disagreeWith(concerns.toArray(Problem[]::new));
        var draft = twoNotes(feedbackId, concerns);

        var receipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.REACTED_DISAGREE);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.REACTED_DISAGREE);
        });
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(draft)))
                .isEqualTo(receipt);
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldRefuseARepairThatWouldHoldBackOnlyTheNoteOnAProblemAnsweredSincePublication() {
        var concerns = twoProblems();
        store.prepareAll(workspace.getId(), reviewId, List.of(twoNotes(feedbackId, concerns)));
        disagreeWith(concerns.getFirst());
        UUID revisionId = UUID.randomUUID();

        assertConflict(() -> preparations.prepareRepair(workspace.getId(), reviewId, twoNotes(revisionId, concerns)));
        assertThat(feedback.findById(revisionId)).isEmpty();
        assertThat(reviews.findById(reviewId)
                        .orElseThrow()
                        .getChecks()
                        .path("feedbackComposition")
                        .has(revisionId.toString()))
                .isFalse();
        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(children())
                .extracting(FeedbackCopy::getBody, FeedbackCopy::getState)
                .containsExactly(
                        tuple("Independent note 0", FeedbackCopyState.PLANNED),
                        tuple("Independent note 1", FeedbackCopyState.PLANNED));
    }

    /**
     * The mentor's package for a review that its seal closed prepares as a running review's does, with the copy
     * deadline counted from the seal, and the same package replays its receipt (ADR 0160, RV3 V20 and V28).
     */
    @Test
    void shouldPrepareTheMentorsPackageForASealedReviewAndReplayItsReceipt() {
        sealForMentor("MENTOR");

        var first = inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));
        var replay = inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(first.pieces()).extracting(PreparedFeedback::feedbackId).containsExactly(feedbackId);
        assertThat(replay).isEqualTo(first);
        assertThat(feedback.findById(feedbackId)).isPresent();
        assertThat(children()).hasSize(1);
    }

    /** A review still running, or one whose seal chose another producer, takes no mentor package. */
    @Test
    void shouldRefuseTheMentorsPackageForAReviewThatItsSealDidNotCloseForTheMentor() {
        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_SEALED);
        sealForMentor("LEGACY");
        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_SEALED);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /** Another package for the same feedback is refused by its reason, and the first one stays (V28). */
    @Test
    void shouldRefuseAnotherPackageForTheSameFeedback() {
        sealForMentor("MENTOR");
        inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(true)))))
                .isEqualTo(OnWorkFeedback.Reason.OTHER_CONTENT);
        assertThat(children()).hasSize(1);
    }

    /**
     * RV3 V6 and follow-up 21: once a newer review of the same work has sealed, the older review's package is refused
     * as superseded and nothing is stored. A newer review that is still running, or one that was cancelled, supersedes
     * nothing.
     */
    @Test
    void shouldRefuseTheMentorsPackageOnceANewerReviewOfTheWorkHasSealed() {
        sealForMentor("MENTOR");
        UUID newer = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v2','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                newer,
                workspace.getId(),
                itemId,
                Timestamp.from(AT.plusSeconds(3600)),
                Timestamp.from(AT.plusSeconds(3600)));
        assertThat(rolledBack(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .as("a newer review that is still running")
                .isNotNull();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,stop_reason,ordered_at,created_at,"
                        + "completed_at,sealed_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v3','REQUEST','CANCELLED','CANCELLED_BY_ADMIN',?,?,now(),now(),"
                        + "'ITEM_REVISION','PERSONAL')",
                UUID.randomUUID(),
                workspace.getId(),
                itemId,
                Timestamp.from(AT.plusSeconds(7200)),
                Timestamp.from(AT.plusSeconds(7200)));
        assertThat(rolledBack(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .as("a newer review that was cancelled")
                .isNotNull();

        jdbc.update(
                "UPDATE review SET sealed_at = now(), status = 'COMPLETE', completed_at = now() WHERE id = ?", newer);

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.SUPERSEDED);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /** Follow-up 20: a recipient whose processing is suppressed refuses the mentor's package by that reason. */
    @Test
    void shouldRefuseTheMentorsPackageForARecipientWhoseProcessingIsSuppressed() {
        sealForMentor("MENTOR");
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", developerId);

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.RECIPIENT_UNAVAILABLE);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /** Follow-up 20: a piece that would hold back only the note on an answered problem is no longer publishable. */
    @Test
    void shouldRefuseTheMentorsPackageThatIsNoLongerPublishable() {
        sealForMentor("MENTOR");
        var concerns = twoProblems();
        disagreeWith(concerns.getFirst());

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(twoNotes(feedbackId, concerns)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_PUBLISHABLE);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /**
     * Follow-up 20: the copy deadline counts from the seal, so a mentor package prepared more than two hours after the
     * seal is accepted with a send whose deadline has already passed.
     */
    @Test
    void shouldAcceptALateMentorsPackageWithASendThatIsBornPastItsDeadline() {
        jdbc.update(
                "UPDATE review SET feedback_producer = 'MENTOR', sealed_at = now() - interval '3 hours',"
                        + " status = 'COMPLETE', completed_at = now() WHERE id = ?",
                reviewId);

        inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(jdbc.queryForObject(
                        "SELECT a.expires_at = r.sealed_at + make_interval(secs => ?) AND a.expires_at < now()"
                                + " FROM agent_action a, review r WHERE a.lane_key = ? AND r.id = ?",
                        Boolean.class,
                        OnWorkCopyDeadline.AFTER_SEAL.toSeconds(),
                        "feedback:" + feedbackId,
                        reviewId))
                .isTrue();
    }

    /**
     * Follow-up 20: a closed review with no seal time takes no mentor package; once its seal time is recorded, a partial
     * seal takes it.
     */
    @Test
    void shouldTakeThePackageOfAPartialSealAndRefuseAReviewWithNoSealTime() {
        jdbc.update(
                "UPDATE review SET feedback_producer = 'MENTOR', status = 'PARTIAL', stop_reason = 'EXECUTION_INCOMPLETE',"
                        + " completed_at = now() WHERE id = ?",
                reviewId);
        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_SEALED);

        jdbc.update("UPDATE review SET sealed_at = now() WHERE id = ?", reviewId);

        assertThat(inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))))
                        .pieces())
                .extracting(PreparedFeedback::feedbackId)
                .containsExactly(feedbackId);
    }

    /** The commit holds the review as preparation does, before its own rows; a review that is gone holds nothing. */
    @Test
    void shouldHoldTheReviewForTheMentorsCommitOnlyWhileItExists() {
        assertThat(inTransaction(() -> onWork.hold(workspace.getId(), reviewId)))
                .isTrue();
        assertThat(inTransaction(() -> onWork.hold(workspace.getId(), UUID.randomUUID())))
                .isFalse();
    }

    /** The review as a mentor seal leaves it: pinned to {@code producer}, sealed and complete. */
    private void sealForMentor(String producer) {
        jdbc.update(
                "UPDATE review SET feedback_producer = ?, sealed_at = now(), status = 'COMPLETE', completed_at = now()"
                        + " WHERE id = ?",
                producer,
                reviewId);
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> work.get()));
    }

    /** The work in a transaction that is then rolled back, so it stores nothing. */
    private <T> T rolledBack(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            T result = work.get();
            status.setRollbackOnly();
            return result;
        }));
    }

    private OnWorkFeedback.Reason refusal(Supplier<?> work) {
        var refused = catchThrowableOfType(OnWorkFeedback.Refused.class, () -> inTransaction(work));
        return Objects.requireNonNull(refused, "the package was not refused").reason();
    }

    private static void assertConflict(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(refused.getReason()).startsWith("Some entries are no longer publishable");
        });
    }

    /** Two problems of the supporting result with their own keys, so an answer to one does not reach the other. */
    private List<Problem> twoProblems() {
        var first = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspace.getId(), List.of(supportingResult.getId()))
                .getFirst();
        jdbc.update("UPDATE problem SET key='concern-a' WHERE id=?", first.getId());
        var second = problems.saveAndFlush(Problem.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .resultId(supportingResult.getId())
                .position(1)
                .key("concern-b")
                .severity(first.getSeverity())
                .summary("A separate concern")
                .explanation("This independent concern has its own support.")
                .citations(first.getCitations())
                .basis(first.getBasis())
                .build());
        return List.of(first, second);
    }

    /** The developer disagrees with an earlier delivered piece that cited these problems. */
    private void disagreeWith(Problem... answered) {
        var prior = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        for (int ordinal = 0; ordinal < answered.length; ordinal++)
            basis.saveAndFlush(FeedbackBasis.builder()
                    .id(FeedbackIds.basis(prior.getId(), supportingResult.getId(), answered[ordinal].getId()))
                    .workspaceId(workspace.getId())
                    .feedbackId(prior.getId())
                    .resultId(supportingResult.getId())
                    .problemId(answered[ordinal].getId())
                    .developerId(developerId)
                    .ordinal(ordinal)
                    .build());
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(prior.getId())
                .resolution(FeedbackResolution.DISAGREE)
                .comment("This concern does not apply to the captured behavior.")
                .createdAt(AT)
                .build());
    }

    /** One line note on each problem, each traced to exactly its own problem. */
    private FeedbackDraft twoNotes(UUID id, List<Problem> concerns) {
        var trace = new FeedbackCompositionTrace(
                IntStream.range(0, 2)
                        .mapToObj(position -> new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.LINE_NOTE,
                                position,
                                List.of(new FeedbackCompositionTrace.Support(
                                        supportingResult.getId(),
                                        concerns.get(position).getId()))))
                        .toList(),
                List.of(),
                null,
                null);
        var notes = IntStream.range(0, 2)
                .mapToObj(position -> {
                    UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.LINE_NOTE, position);
                    return new FeedbackCopyInput(
                            copyId,
                            FeedbackCopyKind.LINE_NOTE,
                            position,
                            "Independent note " + position,
                            "src/A.java",
                            10 + position,
                            10 + position,
                            CitationSide.NEW,
                            copyId.toString());
                })
                .toList();
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                null,
                IntStream.range(0, 2)
                        .mapToObj(position -> new FeedbackBasisInput(
                                supportingResult.getId(), concerns.get(position).getId(), position))
                        .toList(),
                notes,
                Map.of(),
                trace,
                null);
    }

    @Test
    void shouldReplaceQueuedConversationFeedbackAndPreventItsSelection() {
        var previous = conversation(developerId);
        store.prepareAll(workspace.getId(), reviewId, List.of(previous));
        UUID nextId = UUID.randomUUID();
        UUID copyId = FeedbackIds.copy(nextId, FeedbackCopyKind.CHAT_TURN, 0);
        var trace = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.CHAT_TURN,
                        0,
                        List.of(new FeedbackCompositionTrace.Support(supportingResult.getId(), null)))),
                List.of(),
                previous.id(),
                supportingResult.getId());
        var next = new FeedbackDraft(
                nextId,
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Discuss the token boundary.",
                previous.basis(),
                List.of(new FeedbackCopyInput(
                        copyId, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copyId.toString())),
                Map.of(),
                trace,
                null);
        store.prepareAll(workspace.getId(), reviewId, List.of(next));
        assertThat(feedback.findById(previous.id()).orElseThrow().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(feedback.findById(nextId).orElseThrow().getReplacesId()).isEqualTo(previous.id());
        assertThat(conversationClaims.claimConversationCopy(
                        workspace.getId(), developerId, previous.id(), runningTurn(developerId), 1))
                .isEmpty();
        var retained = reviews.findById(reviewId)
                .orElseThrow()
                .getChecks()
                .path("feedbackComposition")
                .path(nextId.toString());
        assertThat(retained.path("replacesId").asString())
                .isEqualTo(previous.id().toString());
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(next)).pieces())
                .hasSize(1);
    }

    @Test
    void shouldKeepAnAcceptedPublicPackageWhenAPrivatePackageIsRefused() {
        var publicReceipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId + 1))))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(feedbackId)).isPresent();
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(draft(false))))
                .isEqualTo(publicReceipt);
    }

    @Test
    void shouldRetainQuietWitnessesBesideRaisedFeedbackAndRejectChangedDecisionsOnReplay() {
        var quiet = negativeResult();
        var original = draft(false);
        var exact = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.SUMMARY,
                        0,
                        List.of(new FeedbackCompositionTrace.Support(supportingResult.getId(), null)))),
                List.of(new FeedbackCompositionTrace.QuietDecision(
                        List.of(new FeedbackCompositionTrace.Support(quiet.getId(), null)),
                        "ALREADY_SAID",
                        List.of("github:review-comment:7"))),
                null,
                null);
        var proposal = new FeedbackDraft(
                original.id(),
                original.workspaceId(),
                original.reviewId(),
                original.itemId(),
                original.developerId(),
                original.destination(),
                original.state(),
                original.stopReason(),
                original.body(),
                original.basis(),
                original.copies(),
                original.checks(),
                exact,
                null);
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        var retained = reviews.findById(reviewId)
                .orElseThrow()
                .getChecks()
                .path("feedbackComposition")
                .path(proposal.id().toString());
        assertThat(retained.path("withheld")
                        .required(0)
                        .path("witnessIds")
                        .required(0)
                        .asString())
                .isEqualTo("github:review-comment:7");
        var changed = new FeedbackDraft(
                original.id(),
                original.workspaceId(),
                original.reviewId(),
                original.itemId(),
                original.developerId(),
                original.destination(),
                original.state(),
                original.stopReason(),
                original.body(),
                original.basis(),
                original.copies(),
                original.checks(),
                new FeedbackCompositionTrace(exact.copies(), List.of(), null, null),
                null);
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, List.of(changed)))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(proposal.id()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
    }

    @Test
    void shouldProjectTheReportedCardFieldsThroughPreparationIntoThePracticePageDto() throws IOException {
        var fixture = cardFixture();
        UUID proposal = preparedCard(fixture);
        var card = page.getOwnPracticePageFeedback(workspace.getId()).stream()
                .filter(row -> row.id().equals(proposal))
                .findFirst()
                .orElseThrow();
        assertThat(card.headline())
                .isEqualTo(fixture.path("reported").path("title").asString());
        assertThat(card.body()).isEqualTo(fixture.path("reported").path("body").asString());
        assertThat(card.nextStep())
                .isEqualTo(fixture.path("reported").path("nextStep").asString());
    }

    @Test
    void shouldHideAReadCardWhileItsPracticeIsOnRequestAndShowItAgainAfterTheSwitchBack() throws IOException {
        UUID card = preparedCard(cardFixture());
        assertThat(ownCardIds()).contains(card);
        assertThat(feedback.findById(card).orElseThrow().getDeliveredAt()).isNotNull();

        practiceFeedbackMode("ON_REQUEST");
        assertThat(ownCardIds()).doesNotContain(card);

        practiceFeedbackMode("AUTOMATIC");
        assertThat(ownCardIds()).contains(card);
    }

    private JsonNode cardFixture() throws IOException {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/agent/composer-card.json"))) {
            return mapper.readTree(new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace(
                            "30000000-0000-4000-8000-000000000001",
                            supportingResult.getId().toString()));
        }
    }

    /** Prepares the fixture's card for the developer and lets the developer read the page. */
    private UUID preparedCard(JsonNode fixture) {
        var composed = mapper.treeToValue(fixture.path("prepared"), ComposedFeedback.class);
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(developerId);
        when(candidate.practiceId()).thenReturn(supportingResult.getPracticeId());
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var proposal = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.copyOf(Set.of(supportingResult.getId())), List.of(composed), false, null),
                        List.of(new AdmittedResultSnapshot(supportingResult.getId(), candidate, List.of())),
                        List.of(),
                        Map.of())
                .getFirst();
        // Pattern eligibility has separate coverage. This seam exercises preparation and the visible card fields.
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(resultVisibility.permitsShown(
                        eq(workspace.getId()), anyList(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(supportingResult.getId()));
        return proposal.id();
    }

    private List<UUID> ownCardIds() {
        return page.getOwnPracticePageFeedback(workspace.getId()).stream()
                .map(row -> row.id())
                .toList();
    }

    private void practiceFeedbackMode(String mode) {
        jdbc.update(
                "UPDATE practice SET feedback_mode = ? WHERE workspace_id = ? AND id = ?",
                mode,
                workspace.getId(),
                supportingResult.getPracticeId());
    }

    @Test
    void shouldProjectWhatPreparedPrivatePiecesDecideAndTheRoomTheirComposedIntentUses() {
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var named = supportingResult;
        var grouped = negativeResult();
        var carded = negativeResult();
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var admitted = List.of(snapshot(named), snapshot(grouped), snapshot(carded));
        // One conversation rests on two practices; a composer's page withholding and a card follow.
        var conversation = new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(named.getId(), grouped.getId()),
                "Discuss the shared failure handling.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.CHAT_TURN, 0, support(named, grouped))),
                        List.of(),
                        null,
                        null),
                null);
        var withheld = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(grouped.getId()),
                null,
                List.of(),
                FeedbackStopReason.COMPOSER_WITHHELD,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new FeedbackCompositionTrace.QuietDecision(support(grouped), "BELOW_BAR", List.of())),
                        null,
                        null),
                null);
        var card = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(carded.getId()),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support(carded))),
                        List.of(),
                        null,
                        null),
                new ComposedFeedback.Page(
                        "Keep failure context",
                        "Failures lose their context across these changes.",
                        "Check that the context reaches the caller."));
        var drafts = FeedbackDraftBuilder.build(
                job,
                new FeedbackPackage(
                        List.of(named.getId(), grouped.getId(), carded.getId()),
                        List.of(conversation, withheld, card),
                        false,
                        null),
                admitted,
                List.of(),
                Map.of());
        for (var draft : drafts) store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        // The server withholds the card after it was composed to be delivered; its room stays used.
        var cardId = drafts.getLast().id();
        store.withhold(feedback.findById(cardId).orElseThrow(), FeedbackStopReason.RESULT_MARKED_INCORRECT);
        assertThat(feedback.findById(cardId).orElseThrow().getState()).isEqualTo(FeedbackState.WITHHELD);
        var everything = List.of(named.getId(), grouped.getId(), carded.getId());

        var progress = store.privateProgress(workspace.getId(), reviewId, developerId, everything);
        assertThat(progress.decidedResultIds()).containsExactlyInAnyOrderElementsOf(everything);
        assertThat(progress.practicePageDeliveries()).isEqualTo(1);
        assertThat(progress.conversationDeliveries()).isEqualTo(1);

        // An exact replay changes nothing; a changed piece under the same identity is refused.
        store.prepareAll(workspace.getId(), reviewId, List.of(drafts.getFirst()));
        var changed = drafts.getFirst();
        assertThatThrownBy(() -> store.prepareAll(
                        workspace.getId(),
                        reviewId,
                        List.of(new FeedbackDraft(
                                changed.id(),
                                changed.workspaceId(),
                                changed.reviewId(),
                                changed.itemId(),
                                changed.developerId(),
                                changed.destination(),
                                changed.state(),
                                changed.stopReason(),
                                "Different words for the same piece.",
                                changed.basis(),
                                changed.copies(),
                                changed.checks(),
                                changed.composition(),
                                changed.page()))))
                .isInstanceOf(RuntimeException.class);
        assertThat(store.privateProgress(workspace.getId(), reviewId, developerId, everything))
                .isEqualTo(progress);

        // Only the admitted results asked about count, and only for this review's developer.
        var withoutCard = store.privateProgress(
                workspace.getId(), reviewId, developerId, List.of(named.getId(), grouped.getId()));
        assertThat(withoutCard.decidedResultIds()).containsExactlyInAnyOrder(named.getId(), grouped.getId());
        assertThat(withoutCard.practicePageDeliveries()).isZero();
        assertThat(withoutCard.conversationDeliveries()).isEqualTo(1);
        assertThat(store.privateProgress(workspace.getId(), reviewId, developerId + 1, everything))
                .isEqualTo(PrivateFeedbackProgress.NONE);
        assertThat(store.privateProgress(workspace.getId(), UUID.randomUUID(), developerId, everything))
                .isEqualTo(PrivateFeedbackProgress.NONE);
    }

    /**
     * Label mapping only: visibility, the current developer and pattern support are controlled as in the card
     * projection test above, so this proves what the page names the work, not who may read it.
     */
    @Test
    void shouldNameTheCardEvidenceByTheProvidersOwnLabelAndFallBackToTheKindsDisplayName() {
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var composed = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(supportingResult.getId()),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY, 0, support(supportingResult))),
                        List.of(),
                        null,
                        null),
                new ComposedFeedback.Page(
                        "Cover the failure case",
                        "The failure case has no test.",
                        "Add a test that reaches the failure case."));
        var draft = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(List.of(supportingResult.getId()), List.of(composed), false, null),
                        List.of(snapshot(supportingResult)),
                        List.of(),
                        Map.of())
                .getFirst();
        store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(resultVisibility.permitsShown(
                        eq(workspace.getId()), anyList(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(supportingResult.getId()));

        // The provider's own name for the work, never the kind's noun shared by every pull request.
        String url = "https://github.com/ls1intum/hephaestus/pull/21";
        when(itemLabels.labels(eq(workspace.getId()), anyCollection()))
                .thenReturn(Map.of(
                        itemId,
                        new ItemLabel(
                                itemId,
                                "#21",
                                "Explain the change",
                                "pull request",
                                21,
                                "ls1intum/hephaestus",
                                url,
                                IntegrationKind.GITHUB)));
        var named = evidenceItem(draft.id());
        assertThat(named.label()).isEqualTo("#21");
        assertThat(named.title()).isEqualTo("Explain the change");
        assertThat(named.url()).isEqualTo(url);
        assertThat(named.provider()).isEqualTo(IntegrationKind.GITHUB);
        assertThat(named.removedAt()).isNull();

        // Removed work may keep its name while its address is gone; the removal stays on the reference.
        jdbc.update(
                "UPDATE item SET removed_at=? WHERE workspace_id=? AND id=?",
                Timestamp.from(AT.plusSeconds(60)),
                workspace.getId(),
                itemId);
        when(itemLabels.labels(eq(workspace.getId()), anyCollection()))
                .thenReturn(Map.of(
                        itemId,
                        new ItemLabel(
                                itemId,
                                "#21",
                                "Explain the change",
                                "pull request",
                                21,
                                "ls1intum/hephaestus",
                                null,
                                IntegrationKind.GITHUB)));
        var removed = evidenceItem(draft.id());
        assertThat(removed.label()).isEqualTo("#21");
        assertThat(removed.url()).isNull();
        assertThat(removed.removedAt()).isEqualTo(AT.plusSeconds(60));

        // With no label at all, the kind's human name stands in, and nothing about the provider is invented.
        when(itemLabels.labels(eq(workspace.getId()), anyCollection())).thenReturn(Map.of());
        var unnamed = evidenceItem(draft.id());
        assertThat(unnamed.label()).isEqualTo("Pull or merge request");
        assertThat(unnamed.kind()).isEqualTo("scm.pull_request");
        assertThat(unnamed.provider()).isNull();
        assertThat(unnamed.title()).isNull();
        assertThat(unnamed.url()).isNull();
    }

    private ItemRefDTO evidenceItem(UUID feedbackId) {
        var card = page.getOwnPracticePageFeedback(workspace.getId()).stream()
                .filter(row -> row.id().equals(feedbackId))
                .findFirst()
                .orElseThrow();
        assertThat(card.evidence()).hasSize(1);
        return card.evidence().getFirst().item();
    }

    private AdmittedResultSnapshot snapshot(Result result) {
        var candidate = mock(ResultCandidate.class);
        when(candidate.developerId()).thenReturn(developerId);
        when(candidate.practiceId()).thenReturn(result.getPracticeId());
        return new AdmittedResultSnapshot(result.getId(), candidate, List.of());
    }

    private static List<FeedbackCompositionTrace.Support> support(Result... results) {
        return Arrays.stream(results)
                .map(result -> new FeedbackCompositionTrace.Support(result.getId(), null))
                .toList();
    }

    /** A running first attempt of a Hephaestus turn in the developer's main conversation. */
    private UUID runningTurn(long developer) {
        UUID conversationId = UUID.randomUUID(), turnId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)"
                        + " VALUES (?,?,?,now(),now())",
                conversationId,
                workspace.getId(),
                developer);
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, workspace.getId(), conversationId, "RUNNING", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,started_at,created_at) VALUES (?,?,?,?,?,'RUNNING','APP',1,?,now(),now())",
                turnId,
                workspace.getId(),
                conversationId,
                developer,
                turnId.toString(),
                run);
        return turnId;
    }

    private FeedbackDraft conversation(long developer) {
        UUID id = FeedbackIds.conversation(workspace.getId(), reviewId, developer, List.of(supportingResult.getId()));
        UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.CHAT_TURN, 0);
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developer,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Discuss a focused regression test.",
                List.of(new FeedbackBasisInput(supportingResult.getId(), null, 0)),
                List.of(new FeedbackCopyInput(
                        copyId, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copyId.toString())),
                Map.of(),
                null,
                null);
    }
}
