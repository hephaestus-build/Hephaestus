package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Who answers for the calls of each attempt source. The server does not start while a source has no owner for a port
 * that its calls need, or two: a missing fence or limit would otherwise admit every call.
 */
@Component
@ConditionalOnAgentRuntime
class AttemptCallOwners {
    private static final Set<CallSource> EVERY = EnumSet.allOf(CallSource.class);

    /** A mentor attempt calls in process, so no gateway credential names it. */
    private static final Set<CallSource> OVER_THE_GATEWAY = EnumSet.of(CallSource.REVIEW, CallSource.TURN);

    /** Every source sends inside a fence of its owner. */
    private static final Set<CallSource> FENCED = EVERY;

    /** The sources whose fence decides by itself whether the call may go, so no check before it is needed. */
    private static final Set<CallSource> DECIDED_AT_SEND = EnumSet.of(CallSource.REVIEW);

    /** A turn's calls are bounded by its turn's ceiling instead. */
    private static final Set<CallSource> LIMITED = EnumSet.of(CallSource.REVIEW, CallSource.MENTOR);

    private final Map<CallSource, GatewayAttempts> gateway;
    private final Map<CallSource, AttemptCallScope> scopes;
    private final Map<CallSource, AttemptCallBilling> billing;
    private final Map<CallSource, AttemptCallFence> fences;
    private final Map<CallSource, AttemptCallLimits> limits;

    AttemptCallOwners(
            List<GatewayAttempts> gateway,
            List<AttemptCallScope> scopes,
            List<AttemptCallBilling> billing,
            List<AttemptCallFence> fences,
            List<AttemptCallLimits> limits) {
        this.gateway = bySource(GatewayAttempts.class, OVER_THE_GATEWAY, gateway);
        this.scopes = bySource(AttemptCallScope.class, EVERY, scopes);
        this.billing = bySource(AttemptCallBilling.class, EVERY, billing);
        this.fences = bySource(AttemptCallFence.class, FENCED, fences);
        this.limits = bySource(AttemptCallLimits.class, LIMITED, limits);
    }

    private static <T extends CallOwner> Map<CallSource, T> bySource(
            Class<T> port, Set<CallSource> required, List<T> owners) {
        var found = new EnumMap<CallSource, T>(CallSource.class);
        for (T owner : owners)
            if (found.put(owner.source(), owner) != null)
                throw new IllegalStateException(port.getSimpleName() + " has two owners for " + owner.source());
        if (!found.keySet().equals(required))
            throw new IllegalStateException(
                    port.getSimpleName() + " needs an owner for " + required + ", not for " + found.keySet());
        return found;
    }

    GatewayAttempts gateway(CallSource source) {
        return Objects.requireNonNull(gateway.get(source), "no gateway credential names this source");
    }

    AttemptCallScope scope(CallSource source) {
        return Objects.requireNonNull(scopes.get(source));
    }

    AttemptCallBilling billing(CallSource source) {
        return Objects.requireNonNull(billing.get(source));
    }

    /** The fence around the source's sends. */
    AttemptCallFence fence(CallSource source) {
        return Objects.requireNonNull(fences.get(source));
    }

    boolean decidesAtSend(CallSource source) {
        return DECIDED_AT_SEND.contains(source);
    }

    /** The limits on the source's work; null for a source whose calls have none here. */
    @Nullable
    AttemptCallLimits limits(CallSource source) {
        return limits.get(source);
    }
}
