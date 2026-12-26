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
 * The bound: {@code docs/decisions/0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md}.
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
     * Only workspace calls use this precheck. Judged per funding source so an exhausted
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

    /** The header and metric keep their existing values. The response body explains the specific hold. */
    record HoldRefusal(ProxyRefusal refusal, LlmBudgetHold reason) {}

    /**
     * Why the call cannot open, or {@code null} if its purse can hold its upper bound. A route without a workspace
     * passes, because instance model tests and drafts use the installation budget. For a capped purse, the ledger
     * counts this month's spend and the bounds of open and unmeasured calls. This call's bound must fit too. The
     * check runs under the workspace's hold lock just before the insert in the same transaction. It sees calls from
     * every replica without a cache.
     *
     * @param purse the funding source of the row. A turn with unreadable rates uses the instance purse on any route.
     * @param pricing the frozen price state. An unchosen budget permits only free calls and capability probes.
     */
    @Nullable
    HoldRefusal holdRefusal(
            ProxyRouting routing, UsageFundingSource purse, UsagePricingState pricing, @Nullable BigDecimal boundUsd) {
        Long workspaceId = routing.workspaceId();
        if (workspaceId == null) return null;
        UsageSourceType source = routing.attempt().sourceType();
        var hold = budgetService.hold(workspaceId, source, purse, pricing, boundUsd);
        var refusal = refusal(hold, source);
        return refusal == null ? null : new HoldRefusal(refusal, hold);
    }

    /**
     * The mentor ends its request on {@link ProxyRefusal#BUDGET}. If only open calls prevent a hold, it gets
     * {@link ProxyRefusal#BUDGET_HELD} and tries again on the next claim. A sandbox ends its run on either
     * refusal, so its calls keep {@link ProxyRefusal#BUDGET}. An unknown monthly cost also ends the request,
     * because nobody knows when a price will become available. An unchosen budget refuses paid calls.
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

    /** After a call opens or ends, the next call must read the updated ledger. */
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
