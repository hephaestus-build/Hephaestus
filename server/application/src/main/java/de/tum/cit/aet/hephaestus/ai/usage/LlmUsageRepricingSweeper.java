package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelService;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.PerOrganization;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Retries missing prices for verified usage in every month, oldest first, a bounded batch for each pass.
 *
 * <p>The repository owns candidate eligibility, and the per-row repricer repeats the stored guards
 * atomically. Unknown or unverifiable measurements cannot be repaired by adding rates. Resolving a
 * price clears a capped purse's pause only when no other unpriced usage remains.
 *
 * <p>A row priced already keeps its stored amount. Outcome counters describe selected candidates, not
 * unknown or unverifiable records excluded from the work list.
 */
@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("Repricing the instance's ledger is inherently cross-workspace; touches spend metadata only")
public class LlmUsageRepricingSweeper {

    private static final Logger log = LoggerFactory.getLogger(LlmUsageRepricingSweeper.class);

    /**
     * Bounds one pass of one workspace. Generous, because the case this exists for is a catalogue gap that left a whole
     * month's rows unpriced at once, and clearing that in one pass is the point — but still bounded, so a
     * pathological backlog cannot hold the scheduler lock indefinitely.
     */
    static final int MAX_ROWS_PER_PASS = 5_000;

    private final LlmUsageEventRepository usageRepository;
    private final LedgerPlaces places;
    private final LlmUsageRepricer repricer;
    private final MeterRegistry meterRegistry;

    /**
     * Where this replica's next pass resumes in each workspace, and in the calls that have none. Each replica keeps its
     * own place; any of them reaches every row in turn.
     */
    private final PerOrganization<Map<Optional<Long>, UUID>> resumeAfter =
            new PerOrganization<>(ConcurrentHashMap::new);

    public LlmUsageRepricingSweeper(
            LlmUsageEventRepository usageRepository,
            LedgerPlaces places,
            LlmUsageRepricer repricer,
            MeterRegistry meterRegistry) {
        this.usageRepository = usageRepository;
        this.places = places;
        this.repricer = repricer;
        this.meterRegistry = meterRegistry;
    }

    @OrganizationJob
    @Scheduled(cron = "0 */15 * * * *")
    @SchedulerLock(name = "llm-usage-reprice", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void reprice() {
        repriceNow();
    }

    /**
     * Reprices the oldest eligible verified usage of every month.
     *
     * @return how many rows each outcome applied to
     */
    public Map<LlmUsageRepricer.ResultOutcome, Integer> repriceNow() {
        var tally = new EnumMap<LlmUsageRepricer.ResultOutcome, Integer>(LlmUsageRepricer.ResultOutcome.class);
        places.visit(workspaceId -> repriceBatch(nextPage(workspaceId))
                .forEach((outcome, rows) -> tally.merge(outcome, rows, Integer::sum)));
        return tally;
    }

    private List<UnpricedLedgerRow> nextPage(@Nullable Long workspaceId) {
        var page = PageRequest.of(0, MAX_ROWS_PER_PASS);
        var resume = resumeAfter.current();
        var place = Optional.ofNullable(workspaceId);
        var afterRow = Optional.ofNullable(resume.get(place))
                .flatMap(usageRepository::findById)
                .orElse(null);
        List<UnpricedLedgerRow> unpriced = afterRow == null
                ? usageRepository.findUnpriced(workspaceId, page)
                : usageRepository.findUnpricedAfter(workspaceId, afterRow.getOccurredAt(), afterRow.getId(), page);
        // A full page resumes after its last row next time; a short one reached the end, so the next pass starts over.
        if (unpriced.size() < MAX_ROWS_PER_PASS) resume.remove(place);
        else resume.put(place, unpriced.getLast().id());
        return unpriced;
    }

    /** The scheduled pass picks up any overflow and calls measured after the repair. */
    @TransactionalEventListener
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void onPriceCompleted(LlmModelService.LlmModelPriceCompletedEvent event) {
        var page = PageRequest.of(0, MAX_ROWS_PER_PASS);
        places.visit(
                workspaceId -> repriceBatch(usageRepository.findUnpricedForPrice(workspaceId, event.priceId(), page)));
    }

    private Map<LlmUsageRepricer.ResultOutcome, Integer> repriceBatch(List<UnpricedLedgerRow> unpriced) {
        Map<LlmUsageRepricer.ResultOutcome, Integer> tally = new EnumMap<>(LlmUsageRepricer.ResultOutcome.class);
        for (LlmUsageRepricer.ResultOutcome outcome : LlmUsageRepricer.ResultOutcome.values()) {
            tally.put(outcome, 0);
        }
        if (unpriced.isEmpty()) {
            return tally;
        }
        for (UnpricedLedgerRow row : unpriced) {
            LlmUsageRepricer.ResultOutcome outcome;
            try {
                outcome = repricer.reprice(row);
            } catch (RuntimeException e) {
                // One row's catalogue lookup failing must not abandon the rest of the month's backlog:
                // the whole purpose of this pass is to unblock a workspace, and a partial unblock is
                // still no unblock.
                log.warn("llm.usage.reprice: event {} could not be repriced: {}", row.id(), e.toString());
                meterRegistry.counter(AgentMetrics.LLM_USAGE_REPRICE_FAILURE).increment();
                continue;
            }
            tally.merge(outcome, 1, Integer::sum);
        }
        meterRegistry
                .counter(AgentMetrics.LLM_USAGE_REPRICE_UNRESOLVED)
                .increment(tally.getOrDefault(LlmUsageRepricer.ResultOutcome.UNIDENTIFIABLE, 0));
        log.info(
                "llm.usage.reprice: {} unpriced event(s) selected; {} repriced, {} still awaiting a catalogue price, "
                        + "{} have no price that can be resolved from their stored catalog references",
                unpriced.size(),
                tally.get(LlmUsageRepricer.ResultOutcome.REPRICED),
                tally.get(LlmUsageRepricer.ResultOutcome.STILL_UNPRICEABLE),
                tally.get(LlmUsageRepricer.ResultOutcome.UNIDENTIFIABLE));
        return tally;
    }
}
