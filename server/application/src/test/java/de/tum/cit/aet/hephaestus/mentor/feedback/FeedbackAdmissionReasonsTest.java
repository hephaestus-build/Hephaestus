package de.tum.cit.aet.hephaestus.mentor.feedback;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageAdmission;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FeedbackAdmissionReasonsTest {
    private final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    private final UUID reviewId = UUID.randomUUID();
    private final ReviewSnapshot snapshot = new ReviewSnapshot(
            reviewId,
            1,
            new ItemRef(1, 3, new ItemKind("scm.pull_request"), 42L, null, null),
            ReviewKind.ITEM,
            null,
            ReviewOrigin.EVENT,
            0,
            List.of(new PinnedPractice(
                    5,
                    8,
                    DefinitionTestFixtures.definition(),
                    "v6:" + "a".repeat(64),
                    new ReviewMethod(6, "a".repeat(64), List.of()),
                    PracticeLevel.ITEM)));
    private final Result current = Result.builder()
            .id(UUID.randomUUID())
            .workspaceId(1)
            .reviewId(reviewId)
            .practiceId(5)
            .practiceVersionId(8L)
            .itemId(3)
            .developerId(7L)
            .outcome(ResultOutcome.NOT_MET)
            .evidenceVersion((short) 1)
            .summary("Add a focused test.")
            .recordedAt(now.minusSeconds(60))
            .build();
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final Practices practices = mock(Practices.class);
    private final FeedbackQueryRepository queries = mock(FeedbackQueryRepository.class);
    private final FeedbackGate gate = mock(FeedbackGate.class);
    private final PreviousPracticePageFeedback previous = mock(PreviousPracticePageFeedback.class);
    private final ReviewContextResults readContext = mock(ReviewContextResults.class);
    private final FeedbackReviews supportReviews = mock(FeedbackReviews.class);
    private final PracticePageSupportReader support =
            new PracticePageSupportReader(previous, practices, queries, readContext, supportReviews);
    private final PracticePageAdmission pageAdmission =
            new PracticePageAdmission(reviews, practices, support, new PracticePageFeedbackRouter(), gate);

    @BeforeEach
    void setup() {
        when(readContext.readAsContext(anyLong(), any(), any())).thenAnswer(call -> call.getArgument(2));
        when(reviews.find(1, reviewId)).thenReturn(Optional.of(snapshot));
        when(supportReviews.sendFacts(1, List.of(reviewId)))
                .thenReturn(List.of(
                        new FeedbackReviews.SendFacts(reviewId, ReviewStatus.COMPLETE, ReviewOrigin.EVENT, 0, now)));
        when(gate.mode(current)).thenReturn(FeedbackMode.AUTOMATIC);
        var version = PracticeContractFixtures.version(8, 1, "Focused tests", "AUTHOR");
        when(practices.versions(1, Set.of(8L))).thenReturn(Map.of(8L, version));
        when(practices.practices(1, Set.of(5L))).thenReturn(Map.of(5L, PracticeContractFixtures.practice(version)));
        when(previous.find(1, 7, 5L, null, now, null)).thenReturn(Optional.empty());
        when(queries.findPageSupport(anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(List.of(current));
    }

    @Test
    void preservesPermissionRefusalWhenThePrimaryResultIsOutsideTheSupportWindow() {
        var about = resultBuilder(current)
                .recordedAt(now.minusSeconds(100 * 86400L))
                .build();
        var historical = resultBuilder(current).id(UUID.randomUUID()).itemId(4).build();
        when(queries.findPageSupport(anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(List.of(historical));
        when(gate.evaluateComposition(any(), anyLong(), anyList(), any())).thenAnswer(call -> {
            List<Result> rows = call.getArgument(2);
            boolean allowed = rows.equals(List.of(about));
            return new FeedbackCheck(
                    FeedbackCheckStage.COMPOSITION,
                    allowed,
                    allowed ? null : FeedbackStopReason.EVIDENCE_NOT_PERMITTED,
                    now,
                    new FeedbackCheckFacts(0, 0, true, allowed, true, true, false, true, true, false));
        });
        var selected = support.select(1, 7, 5, about.getReviewId(), now, null);
        assertThat(selected.evidence()).containsExactly(historical);
        var admission = pageAdmission.decide(about, selected.evidence(), selected, now);
        assertThat(admission.decision()).isEqualTo(PracticePageDecision.GATE_REFUSED);
        assertThat(admission.stopReason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
    }

    @Test
    void refusesToInventBackfillOriginForMissingReviewAuthority() {
        when(reviews.find(1, reviewId)).thenReturn(Optional.empty());
        var selection = new PracticePageSupportReader.Selection(Optional.empty(), List.of(current));
        assertThatThrownBy(() -> pageAdmission.decide(current, selection.evidence(), selection, now))
                .isInstanceOf(NoSuchElementException.class);
    }
}
