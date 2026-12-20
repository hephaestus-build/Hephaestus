package de.tum.cit.aet.hephaestus.mentor.agent.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemberAiReadinessAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long ACCOUNT = 10L;
    private static final ModelRoute ROUTE = new ModelRoute(
            WORKSPACE,
            5L,
            UsageFundingSource.WORKSPACE,
            DataHandlingTier.CLOUD,
            new ModelTarget(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE));

    private final ConversationAdmission admission = mock(ConversationAdmission.class);
    private final PersonProcessingSuppression suppression = mock(PersonProcessingSuppression.class);
    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final MemberAiReadinessAdapter adapter =
            new MemberAiReadinessAdapter(admission, suppression, preferences, routes);

    @BeforeEach
    void setUp() {
        lenient().when(suppression.isAccountSuppressed(ACCOUNT)).thenReturn(false);
        choose(AiChoice.CLOUD);
        lenient()
                .when(routes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(ACCOUNT)))
                .thenReturn(Optional.of(ROUTE));
    }

    @Test
    void shouldAdmitTheReviewWhenAModelServesTheMembersChoice() {
        assertThat(adapter.practiceReviewRefusal(WORKSPACE, ACCOUNT)).isEmpty();
    }

    @Test
    void shouldRefuseAsErasedBeforeAnyOtherReasonWhenTheAccountIsSuppressed() {
        lenient().when(suppression.isAccountSuppressed(ACCOUNT)).thenReturn(true);
        choose(AiChoice.NO_AI);

        assertThat(adapter.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(AiRefusalReason.PERSON_ERASED);
    }

    @Test
    void shouldRefuseAsNoAiWhenTheMemberChoseNoAi() {
        choose(AiChoice.NO_AI);

        assertThat(adapter.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(AiRefusalReason.NO_AI);
    }

    @Test
    void shouldAdmitTheReviewOfAMemberWithoutAChoice() {
        choose(null);

        assertThat(adapter.practiceReviewRefusal(WORKSPACE, ACCOUNT)).isEmpty();
    }

    @Test
    void shouldRefuseAsUnavailableWhenNoReviewModelServesTheMember() {
        choose(null);
        lenient()
                .when(routes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(ACCOUNT)))
                .thenReturn(Optional.empty());

        assertThat(adapter.practiceReviewRefusal(WORKSPACE, ACCOUNT)).contains(AiRefusalReason.UNAVAILABLE);
    }

    @Test
    void shouldReportHephaestusOwnAdmissionWhenAskedForTheConversation() {
        lenient()
                .when(admission.refusal(WORKSPACE, ACCOUNT))
                .thenReturn(Optional.of(ConversationRefusal.CHOICE_REQUIRED));

        assertThat(adapter.conversationRefusal(WORKSPACE, ACCOUNT)).contains(AiRefusalReason.CHOICE_REQUIRED);
    }

    private void choose(@Nullable AiChoice choice) {
        lenient().when(preferences.forDeveloper(ACCOUNT)).thenReturn(new MemberAiPreferences.Decision(choice));
    }
}
