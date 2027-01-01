package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * This month's calls of unknown cost, as a gauge for each source. One query each pass, off the request paths, so a
 * scrape reads no database. A failed pass keeps the last values: a block that holds keeps its alert, and the grant
 * refusals that the block causes also fire it.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Counts calls of the whole instance; its gauge names no workspace")
public class UnknownCostSampler {

    private static final Logger log = LoggerFactory.getLogger(UnknownCostSampler.class);

    private final LlmUsageEventRepository usage;
    private final Map<UsageSourceType, AtomicLong> calls = new EnumMap<>(UsageSourceType.class);

    UnknownCostSampler(LlmUsageEventRepository usage, MeterRegistry meters) {
        this.usage = usage;
        // Each series exists from the start, so the alert has a series to read before the first call of unknown cost.
        for (UsageSourceType source : List.of(UsageSourceType.PERSONAL_CONVERSATION, UsageSourceType.PROBE)) {
            AtomicLong count = new AtomicLong();
            calls.put(source, count);
            Gauge.builder(AgentMetrics.LLM_USAGE_UNKNOWN_COST_CALLS, count, AtomicLong::get)
                    .description("This UTC month's model calls whose cost nobody knows, by source")
                    .tag("source", source.name().toLowerCase(Locale.ROOT))
                    // Micrometer holds a gauge's value weakly; the registry must own it or the series reads NaN after a
                    // GC.
                    .strongReference(true)
                    .register(meters);
        }
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 60, initialDelay = 10, timeUnit = TimeUnit.SECONDS)
    public void sample() {
        try {
            Map<UsageSourceType, Long> counts = new EnumMap<>(UsageSourceType.class);
            for (var row : usage.unknownCostCallsThisMonth())
                counts.put(UsageSourceType.valueOf(row.getSource()), row.getCalls());
            calls.forEach((source, count) -> count.set(counts.getOrDefault(source, 0L)));
        } catch (RuntimeException failed) {
            log.warn(
                    "Could not count this month's model calls of unknown cost; the gauge keeps its last values",
                    failed);
        }
    }
}
