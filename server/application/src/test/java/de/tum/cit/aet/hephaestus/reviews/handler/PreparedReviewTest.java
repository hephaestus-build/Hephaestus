package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.CopySupport;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.QuietDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace.Support;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewOnWork;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class PreparedReviewTest extends BaseUnitTest {
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AdmittedResultProjectionService projection = mock(AdmittedResultProjectionService.class);
    private final FeedbackCompositionService composition = mock(FeedbackCompositionService.class);
    private final AdmittedResultQuery proof = mock(AdmittedResultQuery.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final CompositionAdmissions admission = new CompositionAdmissions(
            mock(ResultAdmissionService.class),
            mock(AgentRuns.class),
            mock(ReviewJobRepository.class),
            manager,
            proof,
            mock(ReviewJobAssignments.class),
            projection,
            mock(AttemptCopyReceipts.class),
            mock(PublicHistoryContentSource.class),
            composition);
    private final UUID problemId = UUID.randomUUID();
    private final Support support = new Support(UUID.randomUUID(), problemId);
    private final FeedbackAnchor location = new FeedbackAnchor("Menu.java", 3, 3, CitationSide.NEW);

    @BeforeEach
    void setup() {
        job.setAdmissionAttempt(0);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    @Test
    void shouldSkipCitationLookupWhenNothingWasPrepared() {
        assertThat(admission.preparedReview(job)).isEmpty();
        verifyNoInteractions(proof, projection);
    }

    @Test
    void shouldRestoreTheFirstSupportedCitationAtThePlacedLine() {
        var anchor = new ComposedFeedback.Anchor(problemId, 1);
        when(projection.admitted(job, List.of(), false))
                .thenReturn(new AdmittedResultProjectionService.Admitted(
                        List.of(),
                        Set.of(),
                        Map.of(
                                new ComposedFeedback.Anchor(UUID.randomUUID(), 0),
                                location,
                                new ComposedFeedback.Anchor(problemId, 2),
                                location,
                                anchor,
                                location)));
        var trace = new FeedbackCompositionTrace(
                List.of(new CopySupport(FeedbackCopyKind.LINE_NOTE, 1, List.of(support))), List.of(), null, null);
        stored(new PreparedReviewOnWork(
                null,
                "Unsupported",
                List.of(
                        new PreparedReviewOnWork.Note(0, "Other note", location),
                        new PreparedReviewOnWork.Note(1, "Move the read", location)),
                trace));

        var review = admission.preparedReview(job).orElseThrow();

        assertThat(review.summary()).isNull();
        assertThat(review.notes())
                .containsExactly(new CompositionAdmissions.PreparedNote("Move the read", List.of(support), anchor));
    }

    @Test
    void shouldKeepTheSupportedSummaryWhenTheNoteHasLostItsAnchor() {
        noCitationsAdmitted();
        var trace = new FeedbackCompositionTrace(
                List.of(
                        new CopySupport(FeedbackCopyKind.SUMMARY, 0, List.of(support)),
                        new CopySupport(FeedbackCopyKind.LINE_NOTE, 0, List.of(support))),
                List.of(),
                null,
                null);
        stored(new PreparedReviewOnWork(
                null,
                "Separate the view",
                List.of(new PreparedReviewOnWork.Note(0, "Move the read", location)),
                trace));

        var review = admission.preparedReview(job).orElseThrow();

        assertThat(review.summary()).isEqualTo("Separate the view");
        assertThat(review.summaryBasis()).containsExactly(support);
        assertThat(review.notes()).isEmpty();
    }

    @Test
    void shouldIgnoreAnUncomposedReceipt() {
        noCitationsAdmitted();
        var skipped = new QuietDecision(List.of(support), QuietDecision.NOT_COMPOSED, List.of());
        stored(new PreparedReviewOnWork(
                null, null, List.of(), new FeedbackCompositionTrace(List.of(), List.of(skipped), null, null)));

        assertThat(admission.preparedReview(job)).isEmpty();
    }

    @Test
    void shouldKeepADecisionToStayQuietEvenWithoutText() {
        noCitationsAdmitted();
        var quiet = new QuietDecision(List.of(support), "BELOW_BAR", List.of());
        stored(new PreparedReviewOnWork(
                null, null, List.of(), new FeedbackCompositionTrace(List.of(), List.of(quiet), null, null)));

        assertThat(admission.preparedReview(job).orElseThrow().withheld()).containsExactly(quiet);
    }

    private void noCitationsAdmitted() {
        when(projection.admitted(job, List.of(), false))
                .thenReturn(new AdmittedResultProjectionService.Admitted(List.of(), Set.of(), Map.of()));
    }

    private void stored(PreparedReviewOnWork review) {
        when(composition.preparedReviewOnWork(job)).thenReturn(Optional.of(review));
    }
}
