package de.tum.cit.aet.hephaestus.mentoring.conversations.turn;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmBudgetExhaustedException;
import de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmBudgetNotChosenException;
import de.tum.cit.aet.hephaestus.ai.budgets.usage.LlmUnpricedUsageBlockedException;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * Hephaestus admission, the same for the app and Slack: the person's erasure fence, a runtime, the member's AI
 * choice, a model within it, and the budget that model is paid from.
 */
@Service
@NamedInterface(name = "conversation-turn")
public class ConversationAdmission {

    private final ObjectProvider<RuntimeClient> runtime;
    private final RunModelRoutes routes;
    private final MemberAiPreferences memberAiPreferences;
    private final Removals removals;
    private final RunModelStarts models;
    private final RunModelBudgets budgets;
    private final Counter budgetBlocked;
    private final EmergencyStop stop;
    private final MentoringPermission permission;
    private final RestoreHold restore;

    public ConversationAdmission(
            ObjectProvider<RuntimeClient> runtime,
            RunModelRoutes routes,
            MemberAiPreferences memberAiPreferences,
            Removals removals,
            RunModelStarts models,
            RunModelBudgets budgets,
            MeterRegistry meters,
            EmergencyStop stop,
            MentoringPermission permission,
            RestoreHold restore) {
        this.runtime = runtime;
        this.routes = routes;
        this.memberAiPreferences = memberAiPreferences;
        this.removals = removals;
        this.models = models;
        this.budgets = budgets;
        this.budgetBlocked = meters.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "conversation");
        this.stop = stop;
        this.permission = permission;
        this.restore = restore;
    }

    /** Why Hephaestus declines the account, for a caller that must answer before it stores anything. */
    public Optional<ConversationRefusal> refusal(long workspaceId, long accountId) {
        return refusal(workspaceId, accountId, null);
    }

    /** @param connectionId the connection of the direct messages, or null for the app */
    public Optional<ConversationRefusal> refusal(long workspaceId, long accountId, @Nullable Long connectionId) {
        if (connectionId != null
                && permission
                        .off(workspaceId, connectionId, Conversations.PRIVATE)
                        .isPresent()) return Optional.of(ConversationRefusal.OFF);
        try {
            route(workspaceId, accountId);
            return Optional.empty();
        } catch (ConversationRefusedException refused) {
            return Optional.of(refused.reason());
        }
    }

    /**
     * The model and rates a turn of the account runs with.
     *
     * @throws ConversationRefusedException when Hephaestus declines the account
     * @throws LlmBudgetExhaustedException when the model's budget is used up
     * @throws LlmUnpricedUsageBlockedException when the budget policy blocks an unpriced model
     * @throws LlmBudgetNotChosenException when nobody chose the budget that pays for a paid model
     */
    public ConversationLlmConfig admit(long workspaceId, long accountId) {
        ModelRoute route = route(workspaceId, accountId);
        AdmittedRunModel admitted = models.admit(route);
        ConversationLlmConfig config = ConversationLlmConfig.fromAdmission(admitted);
        UsageFundingSource funding =
                Objects.requireNonNull(config.connectionScope(), "Conversation model must have a funding source");
        LlmBudgetBlockReason blocked = budgets.verdict(workspaceId, route.admittedAs(admitted));
        if (blocked == LlmBudgetBlockReason.NONE) return config;
        budgetBlocked.increment();
        throw switch (blocked) {
            case ORGANIZATION_LIMIT -> LlmBudgetExhaustedException.ofOrganization();
            case EXHAUSTED -> new LlmBudgetExhaustedException(funding);
            case UNPRICED_USAGE_BLOCKED -> new LlmUnpricedUsageBlockedException(funding);
            case NOT_CHOSEN -> new LlmBudgetNotChosenException(funding);
            case NONE -> new IllegalStateException("The budget allows this call");
        };
    }

    private ModelRoute route(long workspaceId, long accountId) {
        if (removals.removedAccounts(Set.of(accountId)).contains(accountId)) {
            throw new ConversationRefusedException(ConversationRefusal.PERSON_ERASED);
        }
        if (stop.isOn() || restore.isUp()) throw new ConversationRefusedException(ConversationRefusal.PAUSED);
        if (permission.off(workspaceId, null, Conversations.PRIVATE).isPresent())
            throw new ConversationRefusedException(ConversationRefusal.OFF);
        if (runtime.getIfAvailable() == null) throw new ConversationRefusedException(ConversationRefusal.UNAVAILABLE);
        return routes.route(workspaceId, RunModelUse.CONVERSATION, accountId)
                .orElseThrow(() -> new ConversationRefusedException(refusalWithoutModel(workspaceId, accountId)));
    }

    private ConversationRefusal refusalWithoutModel(long workspaceId, long accountId) {
        AiChoice choice = memberAiPreferences.forDeveloper(accountId).choice();
        if (choice == AiChoice.NO_AI) return ConversationRefusal.NO_AI;
        // Asking for a choice helps only where a conversation model is ready.
        if (choice == null
                && routes.choiceExcludesEveryReadyModel(
                        workspaceId, RunModelUse.CONVERSATION, List.<@Nullable Long>of(accountId)))
            return ConversationRefusal.CHOICE_REQUIRED;
        return ConversationRefusal.UNAVAILABLE;
    }
}
