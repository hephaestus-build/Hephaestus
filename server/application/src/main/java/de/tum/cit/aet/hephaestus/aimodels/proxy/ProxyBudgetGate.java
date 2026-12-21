package de.tum.cit.aet.hephaestus.aimodels.proxy;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHeadroom;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.cache.CacheLoads;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.math.BigDecimal;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * In-flight budget backstop for the LLM proxy: the submit and claim gates only decide whether a job
 * may <em>start</em>. The ledger holds each call's upper bound from the moment the call opens, and its cost once it is
 * measured. A call opens only while its own bound fits under the cap ({@link #holdRefusal}), like an authorization
 * hold. The holds of one workspace run one at a time ({@link LlmBudgetService#hold}), so calls that open at the same
 * time cannot pass the cap together.
 * The bound: {@code docs/decisions/0026-per-purpose-agent-bindings-and-llm-governance.md}.
 */
@Component
@ConditionalOnAgentRuntime
class ProxyBudgetGate {

    /**
     * How long another replica's call can stay out of this replica's verdict. A call that opened or ended on this
     * replica clears its workspace's verdict at once ({@link #spent}).
     */
    private static final Duration TTL = Duration.ofSeconds(5);

    private static final long MAX_CACHED_WORKSPACES = 10_000;

    private final LlmBudgetService budgetService;
    /** Each workspace's read, loaded outside the cache's lock ({@link CacheLoads}). */
    private final AsyncCache<Long, LlmBudgetHeadroom> headroomByWorkspace;

    ProxyBudgetGate(LlmBudgetService budgetService) {
        this.budgetService = budgetService;
        this.headroomByWorkspace = Caffeine.newBuilder()
                .expireAfterWrite(TTL)
                .maximumSize(MAX_CACHED_WORKSPACES)
                .buildAsync();
    }

    /**
     * An unattributable route (no workspace id) fails open. Judged per funding source so an exhausted
     * host budget cannot 429 calls the workspace pays for through its own provider.
     */
    boolean isBlocked(ProxyRouting routing) {
        Long workspaceId = routing.workspaceId();
        if (workspaceId == null) {
            return false;
        }
        LlmBudgetHeadroom headroom = headroom(workspaceId);
        return headroom != null
                && headroom.cappedFor(routing.connectionScope())
                && headroom.decide().blocks(routing.connectionScope());
    }

    /**
     * Why a call must not open, or {@code null} when its purse holds its upper bound: the spend of the month, every open
     * or unmeasured call at its bound, plus this call's own bound, against the cap. Reads the ledger under the
     * workspace's hold lock, not the cached verdict, so a call that opened a moment ago on any replica counts. Runs in
     * the transaction that opens the call's row, immediately before the insert. An unattributable route (no workspace
     * id) fails open.
     *
     * @param purse the funding source of the call's row, which can differ from the route's: a turn whose rates cannot be
     *     read opens an instance-funded row on any route
     * @param pricing the pricing of the call's frozen price, which a purse that nobody chose refuses unless it is free
     */
    @Nullable
    ProxyRefusal holdRefusal(
            ProxyRouting routing, UsageFundingSource purse, UsagePricingState pricing, @Nullable BigDecimal boundUsd) {
        Long workspaceId = routing.workspaceId();
        if (workspaceId == null) return null;
        UsageSourceType source = routing.attempt().sourceType();
        return refusal(budgetService.hold(workspaceId, source, purse, pricing, boundUsd), source);
    }

    /**
     * The proxy's refusal for a hold's verdict. The mentor ends its request on {@link ProxyRefusal#BUDGET}, so a mentor
     * call that only the workspace's open calls keep out is {@link ProxyRefusal#BUDGET_HELD} and is asked again on the
     * next claim. A sandbox's run ends on either, so its calls keep {@link ProxyRefusal#BUDGET}. A month of unknown cost
     * is final too: repricing can clear it, but nobody can say when. So is a budget that nobody chose: the start gates
     * name that reason, and a hold refuses only a model that was repriced after its start.
     */
    static @Nullable ProxyRefusal refusal(LlmBudgetHold hold, UsageSourceType source) {
        return switch (hold) {
            case FITS -> null;
            case HELD_BY_OPEN_CALLS ->
                source == UsageSourceType.MENTOR_ATTEMPT ? ProxyRefusal.BUDGET_HELD : ProxyRefusal.BUDGET;
            case UNVERIFIABLE, EXHAUSTED, UNBOUNDED, NOT_CHOSEN -> ProxyRefusal.BUDGET;
        };
    }

    /**
     * Whether the purse still refuses the call once every open call of the workspace has ended: its cap is reached.
     * Reads the ledger now. Only the cached pre-check asks it; a hold judges the open calls itself.
     */
    boolean refusesOnceSettled(ProxyRouting routing) {
        Long workspaceId = routing.workspaceId();
        if (workspaceId == null) return false;
        LlmBudgetHeadroom settled = budgetService.settledHeadroom(workspaceId);
        return settled.cappedFor(routing.connectionScope()) && settled.decide().blocks(routing.connectionScope());
    }

    /** A call of the workspace opened or ended, and its bound or cost is in the ledger: the next call reads it again. */
    void spent(long workspaceId) {
        headroomByWorkspace.synchronous().invalidate(workspaceId);
    }

    /** The cached verdict, or one read now outside the cache's lock ({@link CacheLoads}). */
    private @Nullable LlmBudgetHeadroom headroom(long workspaceId) {
        @Nullable
        LlmBudgetHeadroom headroom = CacheLoads.get(headroomByWorkspace, workspaceId, budgetService::headroom);
        return headroom;
    }
}
