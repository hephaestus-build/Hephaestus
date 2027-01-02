package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Tags;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * This month's calls of unknown cost, as a gauge for each source. One query for each workspace and pass, off the request paths, so a
 * scrape reads no database. A failed pass keeps the last values: a block that holds keeps its alert, and the grant
 * refusals that the block causes also fire it.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Counts calls of the whole instance; its gauge names no workspace")
public class UnknownCostSampler {

    private final LlmUsageEventRepository usage;
    private final LedgerPlaces places;

    UnknownCostSampler(LlmUsageEventRepository usage, LedgerPlaces places, StoredGauges gauges) {
        this.usage = usage;
        this.places = places;
        var calls = gauges.rows(AgentMetrics.LLM_USAGE_UNKNOWN_COST_CALLS, this::unknownCostCalls);
        for (UsageSourceType source : List.of(UsageSourceType.PERSONAL_CONVERSATION, UsageSourceType.PROBE)) {
            calls.gauge(
                    AgentMetrics.LLM_USAGE_UNKNOWN_COST_CALLS,
                    "This UTC month's model calls whose cost nobody knows, by source",
                    Tags.of("source", source.name().toLowerCase(Locale.ROOT)),
                    all -> all.stream()
                            .filter(row -> UsageSourceType.valueOf(row.getSource()) == source)
                            .mapToLong(LlmUsageEventRepository.UnknownCostCalls::getCalls)
                            .sum());
        }
    }

    private List<LlmUsageEventRepository.UnknownCostCalls> unknownCostCalls() {
        var calls = new ArrayList<LlmUsageEventRepository.UnknownCostCalls>();
        places.visit(workspaceId -> calls.addAll(usage.unknownCostCallsThisMonth(workspaceId)));
        return calls;
    }
}
