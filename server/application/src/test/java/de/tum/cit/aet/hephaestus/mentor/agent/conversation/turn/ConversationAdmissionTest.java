package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConversationAdmissionTest extends BaseUnitTest {
    private final MemberAiRoutingAdapter routing = mock(MemberAiRoutingAdapter.class);
    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private final ConversationAdmission admission = new ConversationAdmission(
            routing,
            preferences,
            mock(PersonProcessingSuppression.class),
            mock(LlmAdmissionService.class),
            mock(LlmBudgetService.class),
            new SimpleMeterRegistry());

    /**
     * Routing serves no conversation model here: the choice says why. A missing choice is the reason only when a model
     * is ready for someone.
     */
    @ParameterizedTest
    @CsvSource(
            value = {
                "null, true, CHOICE_REQUIRED",
                "null, false, UNAVAILABLE",
                "NO_AI, false, NO_AI",
                "IN_HOUSE_ONLY, true, UNAVAILABLE",
                "CLOUD, true, UNAVAILABLE"
            },
            nullValues = "null")
    void shouldNameWhyNoModelAnswers(@Nullable AiChoice choice, boolean modelReady, ConversationRefusal expected) {
        when(routing.binding(1L, ModelPurpose.CONVERSATION, 20L)).thenReturn(Optional.empty());
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(choice));
        lenient()
                .when(routing.choiceExcludesEveryReadyModel(1L, ModelPurpose.CONVERSATION, List.of(20L)))
                .thenReturn(modelReady);

        assertThat(admission.refusal(1L, 20L)).contains(expected);
    }
}
