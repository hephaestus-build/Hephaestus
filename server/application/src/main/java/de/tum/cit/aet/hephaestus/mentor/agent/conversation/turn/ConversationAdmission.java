package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.mentor.agent.usage.LlmBudgetExhaustedException;
import de.tum.cit.aet.hephaestus.mentor.agent.usage.LlmUnpricedUsageBlockedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * Hephaestus admission, the same for the app and Slack: the person's erasure fence, the member's AI choice, a model
 * within it, and the budget that model is paid from.
 */
@Service
@RequiredArgsConstructor
@NamedInterface(name = "conversation-turn")
public class ConversationAdmission {

    private final MemberAiRoutingAdapter memberAiRouting;
    private final MemberAiPreferences memberAiPreferences;
    private final PersonProcessingSuppression personSuppression;
    private final LlmAdmissionService llmAdmissionService;
    private final LlmBudgetService llmBudgetService;
    private final MeterRegistry meters;

    /** Why Hephaestus declines the account, for a caller that must answer before it stores anything. */
    public Optional<ConversationRefusal> refusal(long workspaceId, long accountId) {
        try {
            binding(workspaceId, accountId);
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
     */
    public ConversationLlmConfig admit(long workspaceId, long accountId) {
        WorkspaceModelAssignment binding = binding(workspaceId, accountId);
        ConversationLlmConfig config = ConversationLlmConfig.fromAdmission(binding, llmAdmissionService.admit(binding));
        UsageFundingSource funding =
                Objects.requireNonNull(config.connectionScope(), "Conversation model must have a funding source");
        LlmBudgetBlockReason blocked = llmBudgetService.decide(workspaceId).forFunding(funding);
        if (blocked == LlmBudgetBlockReason.EXHAUSTED) {
            meters.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "conversation")
                    .increment();
            throw new LlmBudgetExhaustedException(funding);
        }
        if (blocked == LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED) {
            meters.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "conversation")
                    .increment();
            throw new LlmUnpricedUsageBlockedException(funding);
        }
        return config;
    }

    private WorkspaceModelAssignment binding(long workspaceId, long accountId) {
        if (personSuppression.isAccountSuppressed(accountId)) {
            throw new ConversationRefusedException(ConversationRefusal.PERSON_ERASED);
        }
        return memberAiRouting
                .binding(workspaceId, ModelPurpose.CONVERSATION, accountId)
                .orElseThrow(() -> new ConversationRefusedException(refusalWithoutModel(workspaceId, accountId)));
    }

    private ConversationRefusal refusalWithoutModel(long workspaceId, long accountId) {
        AiChoice choice = memberAiPreferences.forDeveloper(accountId).choice();
        if (choice == AiChoice.NO_AI) return ConversationRefusal.NO_AI;
        // Asking for a choice helps only where a conversation model is ready.
        if (choice == null
                && memberAiRouting.choiceExcludesEveryReadyModel(
                        workspaceId, ModelPurpose.CONVERSATION, List.<@Nullable Long>of(accountId)))
            return ConversationRefusal.CHOICE_REQUIRED;
        return ConversationRefusal.UNAVAILABLE;
    }
}
