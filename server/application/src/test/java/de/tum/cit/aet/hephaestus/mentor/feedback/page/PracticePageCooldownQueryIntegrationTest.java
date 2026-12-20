package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.mentor.feedback.AbstractFeedbackIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews.OpportunityRequest;
import de.tum.cit.aet.hephaestus.reviews.result.PageResults;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PracticePageCooldownQueryIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    private PageResults pageResults;

    @Autowired
    private FeedbackViews feedbackViews;

    @Test
    void shouldKeepSeparateCardsForTheSamePracticeWithoutCollapsingTheirIds() {
        var a = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var b = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        var result = result();
        bind(a, result);
        bind(b, result);
        String slug = jdbc.queryForObject("SELECT slug FROM practice WHERE id=?", String.class, result.getPracticeId());
        assertThat(feedback.findLatestPracticePage(workspace.getId(), developerId, Objects.requireNonNull(slug)))
                .hasSize(1);
        assertThat(feedback.findById(a.getId())).isPresent();
        assertThat(feedback.findById(b.getId())).isPresent();
    }

    @Test
    void shouldResolveEachCardOfOnePracticeFromItsOwnPreparationTime() {
        var older = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        var newer = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var first = result();
        bind(older, first);
        bind(newer, first);
        var clean = List.of(
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(60)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(120)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(180)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(240)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(300)));
        var opportunities = pageResults.later(
                workspace.getId(), List.of(developerId), List.of(first.getPracticeId()), AT, AT.plusSeconds(3600));

        clearInvocations(productItems);
        var resolved = feedbackViews.opportunities(
                workspace.getId(),
                opportunities,
                List.of(
                        new OpportunityRequest(older.getId(), first.getPracticeId(), developerId, AT),
                        new OpportunityRequest(
                                newer.getId(), first.getPracticeId(), developerId, AT.plusSeconds(150))));

        assertThat(resolved).containsOnlyKeys(older.getId(), newer.getId());
        assertThat(resolved.keySet()).containsExactly(older.getId(), newer.getId());
        var ofOlder = Objects.requireNonNull(resolved.get(older.getId()));
        assertThat(ofOlder.resolvedAt()).isEqualTo(AT.plusSeconds(180));
        assertThat(ofOlder.cleanWork())
                .extracting(WorkResolution.Work::resultId)
                .containsExactly(
                        clean.get(0).getId(), clean.get(1).getId(), clean.get(2).getId());
        var ofNewer = Objects.requireNonNull(resolved.get(newer.getId()));
        assertThat(ofNewer.resolvedAt()).isEqualTo(AT.plusSeconds(300));
        assertThat(ofNewer.cleanWork())
                .extracting(WorkResolution.Work::resultId)
                .containsExactly(
                        clean.get(2).getId(), clean.get(3).getId(), clean.get(4).getId());
        // The caller's permission check already read the sources, so the resolution reads no freshness.
        verify(productItems, never()).read(any(ItemRef.class), any(), any(), any());
    }
}
