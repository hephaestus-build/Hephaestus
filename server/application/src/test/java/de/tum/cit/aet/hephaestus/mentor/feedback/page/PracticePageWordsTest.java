package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeFeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.result.PageResults;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class PracticePageWordsTest {
    private static final Instant AT = Instant.parse("2026-10-14T00:00:00Z");

    @ParameterizedTest
    @CsvSource({
        "NOT_DECIDED, AUTOMATIC, true, false, false",
        "AUTOMATIC,  OFF,       true,  false, true",
        ",           AUTOMATIC, true,  false, true",
        ",           OFF,       true,  false, false",
        "OFF,        AUTOMATIC, true,  false, false",
        "ON_REQUEST, AUTOMATIC, true,  false, false",
        "AUTOMATIC,  AUTOMATIC, false, false, false",
        ",           OFF,       true,  true,  false",
        "OFF,        AUTOMATIC, true,  true,  false",
        "ON_REQUEST, AUTOMATIC, true,  true,  false",
        "AUTOMATIC,  AUTOMATIC, true,  true,  true",
        "AUTOMATIC,  AUTOMATIC, false, true,  false"
    })
    void shouldShowDeliveredCardsAndAdmitNewCardsOnlyWhileSending(
            @Nullable String chosen, FeedbackMode workspace, boolean inUse, boolean delivered, boolean shown) {
        var piece = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(7L)
                .state(delivered ? FeedbackState.DELIVERED : FeedbackState.READY)
                .createdAt(AT)
                .deliveredAt(delivered ? AT : null)
                .build();
        var result = result(8);
        var practices = mock(Practices.class);
        var present = PracticeContractFixtures.version(9, 2, "Later title", "AUTHOR");
        var feedbackMode =
                chosen == null ? PracticeFeedbackMode.FOLLOWS_WORKSPACE : PracticeFeedbackMode.valueOf(chosen);
        var practice = new PresentPractice(
                5,
                present.practiceSlug(),
                0,
                null,
                inUse,
                inUse ? "ACTIVE" : "DRAFT",
                "scm.pull_request",
                false,
                feedbackMode,
                null,
                present);
        when(practices.practices(1, Set.of(5L))).thenReturn(Map.of(5L, practice));
        var real = basis(practices);
        var basis = mock(PracticePageFeedbackBasis.class);
        when(basis.cardEvidence(1, List.of(piece))).thenReturn(Map.of(piece.getId(), List.of(result)));
        when(basis.practices(eq(1L), anyCollection())).thenAnswer(call -> real.practices(1, call.getArgument(1)));
        when(basis.workspaceFeedbackMode(1)).thenReturn(workspace);
        var visibility = mock(FeedbackVisibilityService.class);
        when(visibility.withdrawnAt(eq(1L), any())).thenReturn(Map.of());
        var gate = mock(FeedbackGate.class);
        if (!delivered) {
            var allowed = mock(FeedbackCheck.class);
            when(allowed.allowed()).thenReturn(true);
            when(gate.evaluateAll(1, List.of(piece), FeedbackCheckStage.EGRESS))
                    .thenReturn(Map.of(piece.getId(), allowed));
        }
        var words = new PracticePageWords(basis, visibility, gate, mock(FeedbackStoreService.class));

        var worded = words.worded(1, List.of(piece), false);

        if (shown)
            assertThat(worded)
                    .singleElement()
                    .satisfies(card ->
                            assertThat(card.practice().current().title()).isEqualTo("Later title"));
        else assertThat(worded).isEmpty();
    }

    @Test
    void shouldCloseACardWhenThePracticeOfAnyOfItsResultsFirstAskedSomethingElse() {
        var practices = mock(Practices.class);
        when(practices.questionChangedAt(1, Set.of(new VersionAt(8, AT), new VersionAt(9, AT), new VersionAt(10, AT))))
                .thenReturn(Map.of(new VersionAt(8, AT), AT.plusSeconds(60), new VersionAt(9, AT), AT.plusSeconds(30)));
        UUID changed = UUID.randomUUID();
        UUID same = UUID.randomUUID();
        UUID unpinned = UUID.randomUUID();

        assertThat(basis(practices)
                        .practiceChangedAt(Map.of(
                                changed, List.of(result(8), result(9)),
                                same, List.of(result(10)),
                                unpinned, List.of(result(null)))))
                .containsOnly(Map.entry(changed, AT.plusSeconds(30)));
    }

    private static PracticePageFeedbackBasis basis(Practices practices) {
        return new PracticePageFeedbackBasis(
                mock(FeedbackBasisRepository.class),
                mock(ResultFactsQuery.class),
                mock(PageResults.class),
                practices,
                mock(FeedbackPractices.class),
                mock(ResultVisibilityPolicy.class),
                mock(FeedbackViews.class));
    }

    private static ResultFacts result(int versionId) {
        return result(Long.valueOf(versionId));
    }

    private static ResultFacts result(@Nullable Long versionId) {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(5)
                .practiceVersionId(versionId)
                .itemId(3)
                .developerId(7L)
                .outcome(ResultOutcome.NOT_MET)
                .evidenceVersion((short) 1)
                .recordedAt(AT)
                .build()
                .facts();
    }
}
