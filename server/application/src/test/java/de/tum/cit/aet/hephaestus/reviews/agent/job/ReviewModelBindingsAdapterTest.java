package de.tum.cit.aet.hephaestus.reviews.agent.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.agent.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReviewModelBindingsAdapterTest extends BaseUnitTest {
    private final MemberAiRoutingAdapter routing = mock(MemberAiRoutingAdapter.class);
    private final ReviewModelBindingsAdapter adapter =
            new ReviewModelBindingsAdapter(routing, mock(ReviewMethodVerifier.class));

    @Test
    void shouldNameNoChoiceForAReviewThatDeclaresNoPeople() {
        assertThat(adapter.choiceExcludesReadyModel(1L, List.of())).isFalse();

        verifyNoInteractions(routing);
    }

    @Test
    void shouldAskRoutingWhetherTheChoiceOfThePeopleExcludesEveryReadyReviewModel() {
        when(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(20L)))
                .thenReturn(true);
        when(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.PRACTICE_REVIEW, List.of(21L)))
                .thenReturn(false);

        assertThat(adapter.choiceExcludesReadyModel(1L, List.of(20L))).isTrue();
        assertThat(adapter.choiceExcludesReadyModel(1L, List.of(21L))).isFalse();
    }
}
