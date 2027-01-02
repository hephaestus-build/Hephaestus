package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts the ended model calls of each provider. A provider of the instance has the slug of its connection. The
 * providers of the workspaces share one name, because a label must not identify a workspace.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Counts calls of the whole instance; its counter names no workspace")
public class ModelCallOutcomes {
    /** What the provider did with a call. */
    enum Outcome {
        /** It answered, also when the answer reached the output maximum. */
        FINISHED,
        /** It was over its rate. The same call asks again after a pause. */
        THROTTLED,
        /** It gave no usable answer, or the answer was lost. */
        FAILED,
        /** The call had a grant, but it did not go to the provider. */
        REFUSED
    }

    private static final String WORKSPACE_OWNED = "workspace_owned";

    /** An admin removed the model while the call ran. */
    private static final String REMOVED = "no_longer_configured";

    private final LlmConnectionRepository connections;
    private final LlmModelRepository models;
    private final MeterRegistry meters;

    @PostConstruct
    void start() {
        register(WORKSPACE_OWNED);
    }

    /** Each series exists before the first call of its provider, so an increase sees that call. */
    @InstallationJob("This registers provider names in the process meter registry.")
    @Scheduled(fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
    public void register() {
        connections.findSlugs().forEach(this::register);
    }

    private void register(String provider) {
        for (var outcome : Outcome.values()) counter(provider, outcome);
    }

    /** Counts when the transaction that settles the call commits. */
    void ended(LlmUsageEvent call, Outcome outcome) {
        var counter = counter(provider(call), outcome);
        TransactionCallbacks.afterCommit(counter::increment);
    }

    private String provider(LlmUsageEvent call) {
        if (call.getFundingSource() == UsageFundingSource.WORKSPACE) return WORKSPACE_OWNED;
        Long model = call.getAppliedInstanceModelId();
        return model == null ? REMOVED : models.findConnectionSlug(model).orElse(REMOVED);
    }

    private Counter counter(String provider, Outcome outcome) {
        return Counter.builder(AgentMetrics.LLM_PROVIDER_CALLS_ENDED)
                .description("Model calls that ended, by provider and outcome")
                .tag("provider", provider)
                .tag("outcome", outcome.name().toLowerCase(Locale.ROOT))
                .register(meters);
    }
}
