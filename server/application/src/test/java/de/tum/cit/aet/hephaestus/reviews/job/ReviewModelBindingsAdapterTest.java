package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings.RequesterAiRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.PrivateReviewChoices;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ReviewModelBindingsAdapterTest extends BaseUnitTest {
    private final RunModelRoutes routing = mock(RunModelRoutes.class);
    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private final ReviewModelBindingsAdapter adapter =
            new ReviewModelBindingsAdapter(routing, mock(ReviewMethodVerifier.class), preferences);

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

    /** A team review asks for the people of its results, as before private reviews: never for one requester. */
    @Test
    void shouldRouteAReviewOfTheWorkspaceForThePeopleOfItsResults() {
        var nobody = Collections.<@Nullable Long>singletonList(null);
        when(routing.routeForPeople(1L, RunModelUse.PRACTICE_REVIEW, nobody)).thenReturn(Optional.empty());

        assertThat(adapter.models(1L, nobody))
                .singleElement()
                .satisfies(slot -> assertThat(slot.model()).isNull());

        verify(routing).routeForPeople(1L, RunModelUse.PRACTICE_REVIEW, nobody);
        verifyNoMoreInteractions(routing);
        verifyNoInteractions(preferences);
    }

    @Test
    void shouldRefuseARequesterWhoHasNotChosenOrChoseNoAi() {
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(null));
        when(preferences.forDeveloper(21L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        when(preferences.forDeveloper(22L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));

        assertThat(adapter.requesterRefusal(1L, 20L)).contains(RequesterAiRefusal.NO_CHOICE);
        assertThat(adapter.requesterRefusal(1L, 21L)).contains(RequesterAiRefusal.NO_AI);
        assertThat(adapter.requesterRefusal(1L, 22L)).isEmpty();
        assertThat(adapter.forReview(1L, 20L)).isEqualTo(PrivateReviewChoices.Answer.NOT_CHOSEN);
        assertThat(adapter.forReview(1L, 21L)).isEqualTo(PrivateReviewChoices.Answer.NOT_PERMITTED);
        assertThat(adapter.forReview(1L, 22L)).isEqualTo(PrivateReviewChoices.Answer.PERMITTED);
        verifyNoInteractions(routing);
    }

    @Test
    void shouldNameTheInHouseChoiceOnlyWhenAnotherModelIsReady() {
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, 20L)).thenReturn(Optional.empty());
        when(routing.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true, false);

        assertThat(adapter.requesterRefusal(1L, 20L)).contains(RequesterAiRefusal.ONLY_IN_HOUSE);
        assertThat(adapter.requesterRefusal(1L, 20L))
                .as("no model is ready at all")
                .isEmpty();
    }

    @Test
    void shouldNameAnOutageOnlyWhenNoReviewModelIsReady() {
        when(routing.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);

        assertThat(adapter.noModelReady(1L)).isFalse();
        assertThat(adapter.noModelReady(2L)).isTrue();
    }
}
