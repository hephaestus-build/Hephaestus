package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReviewModelBindingsAdapterTest extends BaseUnitTest {
    private final RunModelRoutes routing = mock(RunModelRoutes.class);
    private final ReviewModelBindingsAdapter adapter =
            new ReviewModelBindingsAdapter(routing, mock(ReviewMethodVerifier.class));

    @Test
    void shouldNameNoChoiceForAReviewThatDeclaresNoPeople() {
        assertThat(adapter.choiceExcludesReadyModel(1L, List.of())).isFalse();

        verifyNoInteractions(routing);
    }

    @Test
    void shouldAskRoutingWhetherTheChoiceOfThePeopleExcludesEveryReadyReviewModel() {
        when(routing.choiceExcludesEveryReadyModel(1L, RunModelUse.PRACTICE_REVIEW, List.of(20L)))
                .thenReturn(true);
        when(routing.choiceExcludesEveryReadyModel(1L, RunModelUse.PRACTICE_REVIEW, List.of(21L)))
                .thenReturn(false);

        assertThat(adapter.choiceExcludesReadyModel(1L, List.of(20L))).isTrue();
        assertThat(adapter.choiceExcludesReadyModel(1L, List.of(21L))).isFalse();
    }

    @Test
    void shouldNameAnOutageOnlyWhenNoReviewModelIsReady() {
        when(routing.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);

        assertThat(adapter.noModelReady(1L)).isFalse();
        assertThat(adapter.noModelReady(2L)).isTrue();
    }
}
