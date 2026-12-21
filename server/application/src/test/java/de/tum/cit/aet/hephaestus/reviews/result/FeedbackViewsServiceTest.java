package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileChangeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FeedbackViewsServiceTest {

    private final ResultViewQuery views = mock(ResultViewQuery.class);
    private final FeedbackViewsService service =
            new FeedbackViewsService(views, mock(ReviewResultQueryService.class), mock(ResultPresentation.class));

    @Test
    void profileReadsViewsOnDemandWithoutAFreshnessRead() {
        var view = ReviewTestData.view(
                11L,
                UUID.randomUUID(),
                Instant.parse("2026-12-18T12:00:00Z"),
                new ItemKind("scm.issue"),
                ResultOutcome.NOT_MET);
        List<ResultFacts> facts = List.of(view.result());
        when(views.viewsOnDemand(1L, facts)).thenReturn(List.of(view));

        assertThat(service.profile(1L, facts)).containsExactly(ProfileChangeQuery.evidence(view));

        verify(views).viewsOnDemand(1L, facts);
        verify(views, never()).views(anyLong(), anyCollection());
    }
}
