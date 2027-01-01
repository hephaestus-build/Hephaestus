package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MemberReviewAiReadinessTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 10L;
    private static final ModelRoute ROUTE = new ModelRoute(
            WORKSPACE,
            5L,
            UsageFundingSource.WORKSPACE,
            DataHandlingTier.CLOUD,
            new ModelTarget(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE));

    private final Removals removals = mock(Removals.class);
    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final MemberReviewAiReadiness readiness = new MemberReviewAiReadiness(removals, preferences, routes);

    @BeforeEach
    void setUp() {
        lenient().when(removals.removedAccounts(Set.of(ACCOUNT))).thenReturn(Set.of());
        choose(AiChoice.CLOUD);
        lenient()
                .when(routes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(ACCOUNT)))
                .thenReturn(Optional.of(ROUTE));
    }

    @Test
    void shouldAdmitTheReviewWhenAModelServesTheMembersChoice() {
        assertThat(readiness.practiceReviewRefusal(WORKSPACE, ACCOUNT)).isEmpty();
    }

    @Test
    void shouldRefuseAsErasedBeforeAnyOtherReasonWhenTheAccountIsSuppressed() {
        lenient().when(removals.removedAccounts(Set.of(ACCOUNT))).thenReturn(Set.of(ACCOUNT));
        choose(AiChoice.NO_AI);

        assertThat(readiness.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(ReviewAiRefusal.PERSON_ERASED);
    }

    @Test
    void shouldRefuseAsNoAiWhenTheMemberChoseNoAi() {
        choose(AiChoice.NO_AI);

        assertThat(readiness.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(ReviewAiRefusal.NO_AI);
    }

    @Test
    void shouldAdmitTheReviewOfAMemberWithoutAChoice() {
        choose(null);

        assertThat(readiness.practiceReviewRefusal(WORKSPACE, ACCOUNT)).isEmpty();
    }

    @Test
    void shouldRefuseAsUnavailableWhenNoReviewModelServesTheMember() {
        choose(null);
        lenient()
                .when(routes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(ACCOUNT)))
                .thenReturn(Optional.empty());

        assertThat(readiness.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(ReviewAiRefusal.UNAVAILABLE);
    }

    /** Only a ready model that the choice keeps out is the choice's reason; without one, the workspace has no model. */
    @ParameterizedTest
    @CsvSource({"IN_HOUSE_ONLY, true, IN_HOUSE_ONLY", "IN_HOUSE_ONLY, false, UNAVAILABLE", "CLOUD, false, UNAVAILABLE"})
    void shouldNameTheInHouseChoiceOnlyWhenItKeepsAReadyModelOut(
            AiChoice choice, boolean excluded, ReviewAiRefusal expected) {
        choose(choice);
        lenient()
                .when(routes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(ACCOUNT)))
                .thenReturn(Optional.empty());
        lenient()
                .when(routes.choiceExcludesEveryReadyModel(
                        WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(ACCOUNT)))
                .thenReturn(excluded);

        assertThat(readiness.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(expected);
    }

    private void choose(@Nullable AiChoice choice) {
        lenient().when(preferences.forDeveloper(ACCOUNT)).thenReturn(new MemberAiPreferences.Decision(choice));
    }
}
