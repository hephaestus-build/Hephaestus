package de.tum.cit.aet.hephaestus.mentoring.conversations.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmBudgetExhaustedException;
import de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmBudgetNotChosenException;
import de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmUnpricedUsageBlockedException;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.SwitchLevel;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.node.JsonNodeFactory;

class ConversationAdmissionTest extends BaseUnitTest {
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private final RunModelStarts models = mock(RunModelStarts.class);
    private final RunModelBudgets budgets = mock(RunModelBudgets.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RestoreHold restore = mock(RestoreHold.class);
    private final EmergencyStop stop = mock(EmergencyStop.class);
    private final MentoringPermission permission = MentoringSwitchFixtures.allOn();
    private final ConversationAdmission admission = new ConversationAdmission(
            beans.getBeanProvider(RuntimeClient.class),
            routes,
            preferences,
            mock(Removals.class),
            models,
            budgets,
            meters,
            stop,
            permission,
            restore);

    private static final ModelTarget TARGET = new ModelTarget(UsageFundingSource.WORKSPACE, 8L, 9L, 1L);
    private static final ModelRoute ROUTE =
            new ModelRoute(1L, 5L, UsageFundingSource.INSTANCE, DataHandlingTier.CLOUD, TARGET);
    private static final AdmittedRunModel ADMITTED = new AdmittedRunModel(
            "openai-completions",
            "https://models.example.test/v1",
            "test-model",
            128_000,
            4_096,
            null,
            TARGET,
            UsageFundingSource.WORKSPACE,
            JsonNodeFactory.instance.objectNode().put("per1mInputUsd", 10),
            120);

    @BeforeEach
    void hasARuntime() {
        beans.registerSingleton("runtime", mock(RuntimeClient.class));
    }

    /** The page then says that Hephaestus is not set up. It must not take a question that nothing can answer. */
    @Test
    void shouldReportHephaestusUnavailableWhenTheServerHasNoRuntime() {
        beans.destroySingleton("runtime");
        lenient().when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.of(ROUTE));

        assertThat(admission.refusal(1L, 20L)).contains(ConversationRefusal.UNAVAILABLE);
    }

    /** The person gets this answer from the server, so no model says it. */
    @Test
    void shouldPauseConversationsDuringRecovery() {
        when(restore.isUp()).thenReturn(true);
        assertThat(admission.refusal(1L, 20L)).contains(ConversationRefusal.PAUSED);
    }

    @Test
    void shouldSayThatHephaestusIsPausedWithoutAModelWhileTheInstanceIsStopped() {
        when(stop.isOn()).thenReturn(true);

        assertThat(admission.refusal(1L, 20L)).contains(ConversationRefusal.PAUSED);
        assertThat(ConversationRefusal.PAUSED.userMessage()).contains("paused");
        verifyNoInteractions(routes, models, budgets);
    }

    @Test
    void shouldRunTheTurnWithTheAdmittedModelAndPriceWhenItsPurseMaySpend() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.of(ROUTE));
        when(models.admit(ROUTE)).thenReturn(ADMITTED);
        when(budgets.verdict(1L, ROUTE.admittedAs(ADMITTED))).thenReturn(LlmBudgetBlockReason.NONE);

        var config = admission.admit(1L, 20L);

        assertThat(config.upstreamModelId()).isEqualTo("test-model");
        assertThat(config.connectionScope()).isEqualTo(UsageFundingSource.WORKSPACE);
        assertThat(config.connectionId()).isEqualTo(8L);
        assertThat(config.modelId()).isEqualTo(9L);
        assertThat(config.workspaceId()).isEqualTo(1L);
        assertThat(config.target()).isEqualTo(TARGET);
        assertThat(config.price()).isSameAs(ADMITTED.price());
        assertThat(config.timeoutSeconds()).isEqualTo(120);
    }

    @Test
    void shouldRefuseTheTurnAndCountItWhenTheAdmittedConnectionsPurseIsSpent() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.of(ROUTE));
        when(models.admit(ROUTE)).thenReturn(ADMITTED);
        when(budgets.verdict(1L, ROUTE.admittedAs(ADMITTED))).thenReturn(LlmBudgetBlockReason.EXHAUSTED);

        assertThatThrownBy(() -> admission.admit(1L, 20L)).isInstanceOf(LlmBudgetExhaustedException.class);
        assertThat(meters.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "conversation")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldRefuseTheTurnWhenThePolicyBlocksUnpricedUsage() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.of(ROUTE));
        when(models.admit(ROUTE)).thenReturn(ADMITTED);
        when(budgets.verdict(1L, ROUTE.admittedAs(ADMITTED))).thenReturn(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);

        assertThatThrownBy(() -> admission.admit(1L, 20L)).isInstanceOf(LlmUnpricedUsageBlockedException.class);
    }

    /** The admitted model's own provider pays, so the refusal names the workspace admin who chooses its cap. */
    @Test
    void shouldRefuseAPaidTurnWhenNobodyChoseTheBudgetAndNameWhoChooses() {
        when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.of(ROUTE));
        when(models.admit(ROUTE)).thenReturn(ADMITTED);
        when(budgets.verdict(1L, ROUTE.admittedAs(ADMITTED))).thenReturn(LlmBudgetBlockReason.NOT_CHOSEN);

        assertThatThrownBy(() -> admission.admit(1L, 20L))
                .isInstanceOf(LlmBudgetNotChosenException.class)
                .hasMessage("Nobody has chosen a monthly cap for this workspace's own AI provider. "
                        + "A workspace admin chooses an amount or No limit under AI models → Usage and budget.");
        assertThat(meters.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "conversation")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldNameTheInstanceAdminWhenNobodyChoseTheSharedModelBudget() {
        assertThat(new LlmBudgetNotChosenException(UsageFundingSource.INSTANCE))
                .hasMessage("Nobody has chosen a monthly budget for this workspace's shared AI models. "
                        + "An organization admin chooses an amount or No limit under AI budget.");
    }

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
        when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.empty());
        when(preferences.forDeveloper(20L)).thenReturn(new MemberAiPreferences.Decision(choice));
        lenient()
                .when(routes.choiceExcludesEveryReadyModel(1L, RunModelUse.CONVERSATION, List.of(20L)))
                .thenReturn(modelReady);

        assertThat(admission.refusal(1L, 20L)).contains(expected);
    }

    @Test
    void shouldRefuseAConversationWhereAnAdminTurnedPrivateConversationsOff() {
        lenient().when(routes.route(1L, RunModelUse.CONVERSATION, 20L)).thenReturn(Optional.of(ROUTE));
        when(permission.off(1L, 7L, Conversations.PRIVATE)).thenReturn(Optional.of(SwitchLevel.CONNECTION));
        assertThat(admission.refusal(1L, 20L, 7L)).contains(ConversationRefusal.OFF);
        assertThat(admission.refusal(1L, 20L)).as("the app is no connection").isEmpty();

        when(permission.off(1L, null, Conversations.PRIVATE)).thenReturn(Optional.of(SwitchLevel.WORKSPACE));
        assertThat(admission.refusal(1L, 20L)).contains(ConversationRefusal.OFF);
    }
}
