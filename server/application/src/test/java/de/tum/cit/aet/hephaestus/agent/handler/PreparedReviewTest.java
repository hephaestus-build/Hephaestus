package de.tum.cit.aet.hephaestus.agent.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.context.providers.ReviewHistoryContentSource;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.run.AgentRuns;
import de.tum.cit.aet.hephaestus.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.practices.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace.CopySupport;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace.QuietDecision;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace.Support;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.PreparedReviewOnWork;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class PreparedReviewTest extends BaseUnitTest {
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AdmittedResultProjectionService projection = mock(AdmittedResultProjectionService.class);
    private final FeedbackCompositionService composition = mock(FeedbackCompositionService.class);
    private final AdmittedResultQuery proof = mock(AdmittedResultQuery.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ResultAdmissionService admission = new ResultAdmissionService(
            mock(ReviewJobRepository.class),
            proof,
            mock(ReviewJobAssignments.class),
            projection,
            mock(AttemptCopyReceipts.class),
            mock(ReviewHistoryContentSource.class),
            new JsonMapper(),
            manager,
            composition,
            mock(ReviewWriteGuard.class),
            mock(PracticeResultStaging.class),
            mock(AgentRuns.class));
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
        when(projection.anchors(job, List.of()))
                .thenReturn(Map.of(
                        new ComposedFeedback.Anchor(UUID.randomUUID(), 0),
                        location,
                        new ComposedFeedback.Anchor(problemId, 2),
                        location,
                        anchor,
                        location));
        var trace = new FeedbackCompositionTrace(
                List.of(new CopySupport(FeedbackCopyKind.LINE_NOTE, 1, List.of(support))), List.of(), null, null);
        stored(new PreparedReviewOnWork(
                "Unsupported",
                List.of(
                        new PreparedReviewOnWork.Note(0, "Other note", location),
                        new PreparedReviewOnWork.Note(1, "Move the read", location)),
                trace));

        var review = admission.preparedReview(job).orElseThrow();

        assertThat(review.summary()).isNull();
        assertThat(review.notes())
                .containsExactly(new ResultAdmissionService.PreparedNote("Move the read", List.of(support), anchor));
    }

    @Test
    void shouldKeepTheSupportedSummaryWhenTheNoteHasLostItsAnchor() {
        var trace = new FeedbackCompositionTrace(
                List.of(
                        new CopySupport(FeedbackCopyKind.SUMMARY, 0, List.of(support)),
                        new CopySupport(FeedbackCopyKind.LINE_NOTE, 0, List.of(support))),
                List.of(),
                null,
                null);
        stored(new PreparedReviewOnWork(
                "Separate the view", List.of(new PreparedReviewOnWork.Note(0, "Move the read", location)), trace));

        var review = admission.preparedReview(job).orElseThrow();

        assertThat(review.summary()).isEqualTo("Separate the view");
        assertThat(review.summaryBasis()).containsExactly(support);
        assertThat(review.notes()).isEmpty();
    }

    @Test
    void shouldIgnoreAnUncomposedReceipt() {
        var skipped = new QuietDecision(List.of(support), QuietDecision.NOT_COMPOSED, List.of());
        stored(new PreparedReviewOnWork(
                null, List.of(), new FeedbackCompositionTrace(List.of(), List.of(skipped), null, null)));

        assertThat(admission.preparedReview(job)).isEmpty();
    }

    @Test
    void shouldKeepADecisionToStayQuietEvenWithoutText() {
        var quiet = new QuietDecision(List.of(support), "BELOW_BAR", List.of());
        stored(new PreparedReviewOnWork(
                null, List.of(), new FeedbackCompositionTrace(List.of(), List.of(quiet), null, null)));

        assertThat(admission.preparedReview(job).orElseThrow().withheld()).containsExactly(quiet);
    }

    private void stored(PreparedReviewOnWork review) {
        when(composition.preparedReviewOnWork(job)).thenReturn(Optional.of(review));
    }
}
