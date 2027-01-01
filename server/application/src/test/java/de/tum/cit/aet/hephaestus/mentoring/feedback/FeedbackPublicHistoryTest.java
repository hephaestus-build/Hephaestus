package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.check.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemIdentityQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.MirroredThreadStateQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackPublicHistoryTest {
    private final CheckSourceAuthorization authorization = mock(CheckSourceAuthorization.class);
    private final Practices practices = mock(Practices.class);
    private final FeedbackPublicHistory history = new FeedbackPublicHistory(
            mock(FeedbackViews.class),
            mock(FeedbackReviews.class),
            new JsonMapper(),
            authorization,
            practices,
            mock(FeedbackCopyRepository.class),
            mock(ProblemIdentityQuery.class),
            List.of(mock(MirroredThreadStateQuery.class)),
            mock(FeedbackCopiedIdentities.class));

    @Test
    void shouldNameThePracticeByItsSlugAfterItChangedAndLeaveOutADraft() {
        var check = ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .practiceId(5)
                .practiceVersionId(8L)
                .itemId(3)
                .aboutAccountId(7L)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.NOT_MET)
                .evidenceVersion((short) 1)
                .recordedAt(Instant.parse("2026-10-14T00:00:00Z"))
                .build()
                .facts();
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var custody = new HistoryCustody(true, false, List.of(), List.of(), List.of());
        when(authorization.checkAll(1, List.of(check), purpose))
                .thenReturn(Map.of(check.id(), new CheckSourceAuthorization.Check(custody, true)));
        var later = PracticeContractFixtures.version(9, 2, "Later title", "AUTHOR");
        when(practices.practices(1, Set.of(5L)))
                .thenReturn(Map.of(5L, PracticeContractFixtures.practice(later)))
                .thenReturn(Map.of(5L, PracticeContractFixtures.practice(later, false, null)))
                .thenReturn(Map.of());

        assertThat(history.authorizeAll(1, List.of(check), purpose))
                .containsOnly(Map.entry(
                        check.id(),
                        new FeedbackPublicHistory.AuthorizedSupport(check.id(), "focused-tests", custody)));
        assertThat(history.authorizeAll(1, List.of(check), purpose)).isEmpty();
        assertThat(history.authorizeAll(1, List.of(check), purpose)).isEmpty();
    }
}
