package de.tum.cit.aet.hephaestus.reviews.runs.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardReviewChoices;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.reviews.requests.job.BoardReviewChoicesAdapter;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings.RequesterAiRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ReviewModelBindingsAdapterTest extends BaseUnitTest {
    private final RunModelRoutes routing = mock(RunModelRoutes.class);
    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private final ReviewModelBindingsAdapter adapter =
            new ReviewModelBindingsAdapter(routing, mock(ReviewMethodVerifier.class), preferences);
    private final BoardReviewChoices choices = new BoardReviewChoicesAdapter(adapter);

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
    void shouldRefuseARequesterWhoHasNotChosenOrChoseNoAiWithoutAModel() {
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(null));
        when(preferences.forDeveloper(21L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));

        assertThat(adapter.requesterRefusal(1L, 20L)).contains(RequesterAiRefusal.NO_CHOICE);
        assertThat(adapter.requesterRefusal(1L, 21L)).contains(RequesterAiRefusal.NO_AI);
        assertThat(choices.forReview(1L, 20L)).isEqualTo(BoardReviewChoices.Answer.NOT_CHOSEN);
        assertThat(choices.forReview(1L, 21L)).isEqualTo(BoardReviewChoices.Answer.NOT_PERMITTED);
        verifyNoInteractions(routing);
    }

    /** For Cloud, such a ready model is one that nobody declared. */
    @ParameterizedTest
    @EnumSource(
            value = AiChoice.class,
            names = {"IN_HOUSE_ONLY", "CLOUD"})
    void shouldNameTheChoiceOnlyWhileEveryReadyModelIsOutsideIt(AiChoice choice) {
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(choice));
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, 20L)).thenReturn(Optional.empty());
        when(routing.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true, true, false);

        assertThat(adapter.requesterRefusal(1L, 20L)).contains(RequesterAiRefusal.NO_ALLOWED_MODEL);
        assertThat(choices.forReview(1L, 20L)).isEqualTo(BoardReviewChoices.Answer.NOT_PERMITTED);
        assertThat(adapter.requesterRefusal(1L, 20L))
                .as("no model is ready at all")
                .isEmpty();
    }

    @Test
    void shouldPermitARequesterWhoseChoiceAllowsAReadyModel() {
        var model = new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 4L, 1L);
        when(preferences.forDeveloper(22L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, 22L))
                .thenReturn(Optional.of(
                        new ModelRoute(1L, 2L, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, model)));
        when(routing.allowsInReview(1L, null, model)).thenReturn(true);

        assertThat(adapter.requesterRefusal(1L, 22L)).isEmpty();
        assertThat(choices.forReview(1L, 22L)).isEqualTo(BoardReviewChoices.Answer.PERMITTED);
    }

    /** The model of a review with a question reads the words of the requester and the work of the developer. */
    @Test
    void shouldGiveTheRequesterOnlyAModelThatAlsoServesTheDeveloper() {
        var model = new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 4L, 1L);
        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, 22L))
                .thenReturn(Optional.of(
                        new ModelRoute(1L, 2L, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, model)));
        when(routing.allowsInReview(1L, 23L, model)).thenReturn(false);

        assertThat(adapter.modelsForRequester(1L, 22L, List.of(23L)))
                .singleElement()
                .satisfies(slot -> assertThat(slot.model()).isNull());
    }

    @Test
    void shouldNameAnOutageOnlyWhenNoReviewModelIsReady() {
        when(routing.hasReadyModel(1L, RunModelUse.PRACTICE_REVIEW)).thenReturn(true);

        assertThat(adapter.noModelReady(1L)).isFalse();
        assertThat(adapter.noModelReady(2L)).isTrue();
    }
}
