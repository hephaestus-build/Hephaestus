package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** A team's item is never recorded as a person's review: only a team audience reviews it (ADR 0167 decision 1). */
class ReviewRecorderTeamItemTest extends BaseUnitTest {
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewRecorder recorder = new ReviewRecorder(
            reviews,
            mock(ReviewPracticeRepository.class),
            mock(ReviewItemRepository.class),
            mock(OwnerScope.class),
            Clock.systemUTC(),
            mock(ReviewClosure.class),
            mock(ApplicationEventPublisher.class),
            mock(ReviewSourceReads.class),
            mock(FeedbackSending.class),
            mock(ProjectTeamMembership.class));

    @Test
    void shouldRecordNoReviewOfATeamsItemWithoutTheTeamAsItsAudience() {
        var pinned = mock(ItemSnapshot.class);
        var item = mock(ItemRef.class);
        when(pinned.item()).thenReturn(item);
        when(item.kind()).thenReturn(new ItemKind("team.board"));
        var request = ReviewRequest.builder()
                .workspaceId(1)
                .itemId(2)
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .practiceIds(List.of(3L))
                .occasions(Set.of())
                .coalesced(Set.of())
                .build();

        assertThatThrownBy(() -> recorder.record(
                        request,
                        mock(ReviewWorkspace.class),
                        pinned,
                        mock(ReviewPlanner.Plan.class),
                        mock(ReviewSourceReads.UnlockedRead.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A review of a team's item needs the team as its audience.");
        verifyNoInteractions(reviews);
    }
}
