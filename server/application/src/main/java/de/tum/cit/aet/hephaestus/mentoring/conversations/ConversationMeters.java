package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.metrics.ConversationMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;

/** The instance-wide meters of conversations. Each is bound at construction, so no caller can add a label. */
public final class ConversationMeters {

    /** The longest exclusive hold that stays well inside a turn's retries of a busy model call. */
    static final Duration HOLD_TARGET = Duration.ofSeconds(30);

    /** Half a turn's retries of a busy model call: a longer hold can fail turns, and its alert fires. */
    private static final Duration HOLD_ALERT = Duration.ofSeconds(60);

    private final Counter budgetBlocked;
    private final Timer holds;

    public ConversationMeters(MeterRegistry registry) {
        budgetBlocked = registry.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "conversation");
        holds = Timer.builder(ConversationMetrics.CONTEXT_FENCE_HOLD)
                .description("Time a transaction held a workspace's conversation context fence exclusively")
                .serviceLevelObjectives(Duration.ofSeconds(1), Duration.ofSeconds(10), HOLD_TARGET, HOLD_ALERT)
                .register(registry);
    }

    /** A budget refused a conversation its model. */
    public void budgetBlocked() {
        budgetBlocked.increment();
    }

    void fenceHeld(Duration held) {
        holds.record(held);
    }
}
