package de.tum.cit.aet.hephaestus.mentoring.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeFeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.check.PageChecks;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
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
        "AUTOMATIC, OFF, true, true",
        "NOT_DECIDED, AUTOMATIC, true, false",
        ",          AUTOMATIC, true, true",
        ",          OFF, true, false",
        "OFF,       AUTOMATIC, true, false",
        "ON_REQUEST, AUTOMATIC, true, false",
        "AUTOMATIC, AUTOMATIC, false, false"
    })
    void shouldShowACardWhileThePracticeSendsFeedbackToThePage(
            @Nullable String chosen, FeedbackMode workspace, boolean inUse, boolean shown) {
        var piece = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(7L)
                .state(FeedbackState.DELIVERED)
                .createdAt(AT)
                .deliveredAt(AT)
                .build();
        var check = check(8);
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
        when(basis.cardEvidence(1, List.of(piece))).thenReturn(Map.of(piece.getId(), List.of(check)));
        when(basis.practices(eq(1L), anyCollection())).thenAnswer(call -> real.practices(1, call.getArgument(1)));
        when(basis.workspaceFeedbackMode(1)).thenReturn(workspace);
        var visibility = mock(FeedbackVisibilityService.class);
        when(visibility.withdrawnAt(eq(1L), any())).thenReturn(Map.of());
        var words =
                new PracticePageWords(basis, visibility, mock(FeedbackGate.class), mock(FeedbackStoreService.class));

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
                                changed, List.of(check(8), check(9)),
                                same, List.of(check(10)),
                                unpinned, List.of(check(null)))))
                .containsOnly(Map.entry(changed, AT.plusSeconds(30)));
    }

    private static PracticePageFeedbackBasis basis(Practices practices) {
        return new PracticePageFeedbackBasis(
                mock(FeedbackBasisRepository.class),
                mock(CheckFactsQuery.class),
                mock(PageChecks.class),
                practices,
                mock(FeedbackPractices.class),
                mock(CheckVisibilityPolicy.class),
                mock(FeedbackViews.class));
    }

    private static CheckFacts check(int versionId) {
        return check(Long.valueOf(versionId));
    }

    private static CheckFacts check(@Nullable Long versionId) {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(5)
                .practiceVersionId(versionId)
                .itemId(3)
                .aboutAccountId(7L)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.NOT_MET)
                .evidenceVersion((short) 1)
                .recordedAt(AT)
                .build()
                .facts();
    }
}
