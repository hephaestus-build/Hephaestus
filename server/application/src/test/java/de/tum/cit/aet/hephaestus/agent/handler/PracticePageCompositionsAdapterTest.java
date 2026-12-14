package de.tum.cit.aet.hephaestus.agent.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions.Prompt;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.practices.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.practices.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** What the mentor's practice-page call offers, and which of its answers the check refuses. */
@Tag("unit")
class PracticePageCompositionsAdapterTest {
    private static final long ACCOUNT = 5L;
    private static final Instant AT = Instant.parse("2026-12-14T10:00:00Z");
    private static final String QUOTE = "return without the failure cause";

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final SealedReviewReads sealed = mock(SealedReviewReads.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final FeedbackCompositionService composition = mock(FeedbackCompositionService.class);
    private final TransactionTemplate transactions = new TransactionTemplate() {
        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    };
    private final PracticePageCompositionsAdapter adapter = new PracticePageCompositionsAdapter(
            jobs,
            assignments,
            sealed,
            receipts,
            composition,
            mock(AdmittedResultProjectionService.class),
            transactions,
            mapper);
    private final SealedReviewRef review = review();

    @BeforeEach
    void readsRun() {
        when(receipts.indexLateRead(any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
    }

    /** A review can find more unmet practices than one package of feedback holds. Each gets its own decision. */
    @Test
    void shouldDecideEveryUnmetPracticeWhenOnePackageCannotHoldThem() {
        int unmet = OnWorkFeedback.MAX_DRAFTS + 1;
        var rows = results(unmet);
        support(List.of());
        Prompt prompt = adapter.prompt(review, ACCOUNT).orElseThrow();
        assertThat(mapper.readTree(prompt.toolParameters()).at("/properties/cards/items/properties/practiceSlug/enum"))
                .hasSize(unmet);
        var answer = mapper.createObjectNode();
        var cards = answer.putArray("cards");
        for (int practice = 1; practice <= unmet; practice++)
            cards.addObject()
                    .put("practiceSlug", "practice-" + practice)
                    .put("action", "WITHHOLD")
                    .putArray("basedOn")
                    .add(rows.get(practice - 1).id().toString());

        assertThat(adapter.call(review, ACCOUNT, prompt, prompt.toolName(), answer.toString()))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Checked.class,
                        checked -> assertThat(checked.drafts())
                                .hasSize(unmet)
                                .allSatisfy(draft -> assertThat(draft.stopReason())
                                        .isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD)));
    }

    /** A card describes a pattern, so no part of it repeats the words of the current work. */
    @ParameterizedTest
    @ValueSource(strings = {"title", "body", "nextStep"})
    void shouldRefuseACardThatCopiesAQuoteInAnyPart(String part) {
        assertThat(answerWith(Map.of(part, "You " + QUOTE + ".")))
                .isInstanceOfSatisfying(
                        WorkPlaceCompositions.Check.Refused.class,
                        refused -> assertThat(refused.errors())
                                .anySatisfy(error -> assertThat(error).contains("do not copy a quote")));
    }

    /** The page shows "Try next:" between the body and the next step, so words that run across them copy nothing. */
    @Test
    void shouldAcceptACardWhoseBodyAndNextStepOnlyTogetherMatchAQuote() {
        int space = QUOTE.lastIndexOf(' ');
        assertThat(answerWith(
                        Map.of("body", "You " + QUOTE.substring(0, space), "nextStep", QUOTE.substring(space + 1))))
                .isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
    }

    /** What the check says of one new card about a pattern, with {@code parts} in place of its own words. */
    private WorkPlaceCompositions.Check answerWith(Map<String, String> parts) {
        var row = results(1).getFirst();
        support(List.of(occurrence(row.id(), "42"), occurrence(UUID.randomUUID(), "84")));
        Prompt prompt = adapter.prompt(review, ACCOUNT).orElseThrow();
        var answer = mapper.createObjectNode();
        var card = answer.putArray("cards")
                .addObject()
                .put("practiceSlug", "practice-1")
                .put("action", "NEW")
                .put("title", "A pattern")
                .put("body", "A pattern across your work.")
                .put("nextStep", "Try one thing next time.");
        card.putArray("basedOn").add(row.id().toString());
        parts.forEach(card::put);
        return adapter.call(review, ACCOUNT, prompt, prompt.toolName(), answer.toString());
    }

    private SealedReviewRef review() {
        var job = RuntimeReviewTestData.job();
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admission");
        when(jobs.findByIdAndWorkspaceId(job.getId(), job.getWorkspaceId())).thenReturn(Optional.of(job));
        return new SealedReviewRef(job.getWorkspaceId(), job.getReviewId(), job.getId(), "admission");
    }

    /** {@code count} practices, {@code practice-1} first, each with one result that did not meet it. */
    private List<AdmittedResultSnapshot> results(int count) {
        when(assignments.load(any()))
                .thenReturn(IntStream.rangeClosed(1, count)
                        .mapToObj(PracticePageCompositionsAdapterTest::assignment)
                        .toList());
        var rows = IntStream.rangeClosed(1, count)
                .mapToObj(PracticePageCompositionsAdapterTest::notMet)
                .toList();
        when(sealed.forOwner(review.workspaceId(), review.reviewId(), ACCOUNT)).thenReturn(rows);
        return rows;
    }

    private void support(List<PracticePageSupport.Occurrence> occurrences) {
        var page = new PracticePageSupport(
                PracticePageSupport.State.COMPLETE,
                AT,
                occurrences.isEmpty()
                        ? List.of()
                        : List.of(new PracticePageSupport.PracticeSupport(
                                "practice-1", PracticePageDecision.ADMIT, null, occurrences)),
                null);
        var read = new FeedbackCompositionService.Read(
                new FeedbackCompositionContext(page, null), List.of(), List.of(), null, Map.of());
        when(composition.readForPracticePage(any(), any())).thenReturn(read);
        when(composition.readForPreparation(any(), any())).thenReturn(read);
    }

    private static PracticePageSupport.Occurrence occurrence(UUID result, String item) {
        return new PracticePageSupport.Occurrence(
                result,
                "scm.pull_request",
                item,
                ResultOutcome.NOT_MET,
                ReviewOrigin.EVENT,
                "The cause is dropped",
                null,
                null,
                null,
                AT);
    }

    private static ReviewAssignmentSnapshot assignment(int practice) {
        var base = RuntimeReviewTestData.assignment(ACCOUNT, null);
        var pinned = base.practice();
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(base.id().reviewId(), practice, base.id().itemId()),
                base.item(),
                base.version(),
                base.developerId(),
                "practice-" + practice,
                new PinnedPractice(
                        practice,
                        pinned.practiceVersionId(),
                        pinned.definition(),
                        pinned.reviewDigest(),
                        pinned.method(),
                        pinned.level()));
    }

    private static AdmittedResultSnapshot notMet(int practice) {
        return new AdmittedResultSnapshot(
                UUID.randomUUID(),
                new ResultCandidate(
                        practice,
                        21,
                        42,
                        "v1",
                        ACCOUNT,
                        ResultOutcome.NOT_MET,
                        "The cause is dropped",
                        "The handler catches the failure.",
                        new ResultEvidence(
                                List.of(new EvidenceCitation(
                                        new SourceKind("scm.pull-request.core"),
                                        "record",
                                        "record",
                                        null,
                                        null,
                                        3,
                                        3,
                                        QUOTE,
                                        null,
                                        null)),
                                null,
                                null,
                                List.of()),
                        null,
                        new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                        List.of()),
                List.of());
    }
}
