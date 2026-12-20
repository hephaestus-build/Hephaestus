package de.tum.cit.aet.hephaestus.agentruns;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The one home of the agent runtime's capacity numbers. The chart sets each value directly; nothing derives one from
 * another.
 *
 * @param leaseTtl how long a claimed run stays leased without a renewal. A holder that stalls longer loses its run,
 *     and the reaper requeues it. Allow for the database connection timeout: a false expiry stops a live holder.
 * @param turnLeaseTtl the same for a conversation turn. A person waits for the answer, so a lost turn is taken back
 *     sooner; its holder renews every 5 s.
 * @param turns how many conversation turns run at once in the installation; zero stops new turns, and unset runs as many as are asked. The claim
 *     leases no turn beyond it, so a question waits for a free Hephaestus instead.
 * @param leaseRenewal how often a holder renews each lease it holds, and how often each server replica reaps the
 *     expired ones. At most half the lease, so a holder survives one missed renewal.
 * @param reviewRetries how many lost leases a review job survives. A requeue that its holder does not charge, such as
 *     one for missing sandbox room, spends none.
 * @param bandAging how long a queued run waits after it was due before the claim orders it one band higher, and one
 *     more for each further wait. It never rises into the interactive band. This bounds how long scheduled work waits
 *     behind a steady stream of requested work.
 * @param permitAging how long a model call that is not interactive waits for its call pool before the pool orders it one
 *     band higher, and one more for each further wait. It never rises into the interactive band. This bounds how long
 *     a scheduled review's call waits behind a steady stream of other reviews' calls.
 * @param sandboxStart how long a sandbox may take from its claim to its first call to the gateway. A sandbox that
 *     takes longer is deleted, and its subject's next need requests a new one.
 * @param sandboxIdle how long a review sandbox stays after its subject has no queued or leased run. It
 *     covers the step from one run of a subject to its next, such as a review's measuring to its composing. A review
 *     sandbox whose subject's runs are all held, as by a spent budget, goes at once.
 * @param conversationSandboxIdle how long a conversation's sandbox stays warm after its last call to the gateway while
 *     its conversation has no queued or leased run. The next turn after it starts a cold sandbox.
 * @param modelOutageWindow how long after its submission a review keeps waiting for a model provider that answers none
 *     of its calls or limits their rate. An attempt that meets such an outage spends no retry, so this bounds its
 *     measurement and its composition together; the review then ends as provider-unavailable.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.agent.capacity")
public record AgentCapacityProperties(
        @DefaultValue("5m") @NotNull Duration leaseTtl,
        @DefaultValue("60s") @NotNull Duration turnLeaseTtl,
        @Nullable @Min(0) Integer turns,
        @DefaultValue("25s") @NotNull Duration leaseRenewal,
        @DefaultValue("5") @Min(0) int reviewRetries,
        @DefaultValue("10m") @NotNull Duration bandAging,
        @DefaultValue("30s") @NotNull Duration permitAging,
        @DefaultValue("2m") @NotNull Duration sandboxStart,
        @DefaultValue("1m") @NotNull Duration sandboxIdle,
        @DefaultValue("15m") @NotNull Duration conversationSandboxIdle,
        @DefaultValue("2h") @NotNull Duration modelOutageWindow) {

    public AgentCapacityProperties {
        for (Duration limit : List.of(sandboxStart, sandboxIdle, conversationSandboxIdle))
            if (limit.compareTo(Duration.ofSeconds(1)) < 0)
                throw new IllegalArgumentException(
                        "hephaestus.agent.capacity sandbox-start, sandbox-idle and conversation-sandbox-idle must be at"
                                + " least 1s");
        if (bandAging.compareTo(Duration.ofSeconds(1)) < 0)
            throw new IllegalArgumentException("hephaestus.agent.capacity.band-aging must be at least 1s");
        if (permitAging.compareTo(Duration.ofSeconds(1)) < 0)
            throw new IllegalArgumentException("hephaestus.agent.capacity.permit-aging must be at least 1s");
        if (leaseRenewal.compareTo(Duration.ofSeconds(1)) < 0)
            throw new IllegalArgumentException("hephaestus.agent.capacity.lease-renewal must be at least 1s");
        if (turnLeaseTtl.compareTo(Duration.ofSeconds(15)) < 0)
            throw new IllegalArgumentException(
                    "hephaestus.agent.capacity.turn-lease-ttl must be at least 15s: the turn's holder renews every 5s");
        if (modelOutageWindow.isNegative())
            throw new IllegalArgumentException("hephaestus.agent.capacity.model-outage-window must not be negative");
        if (leaseRenewal.multipliedBy(2).compareTo(leaseTtl) > 0)
            throw new IllegalArgumentException(
                    "hephaestus.agent.capacity.lease-renewal must be at most half of lease-ttl, so a holder survives"
                            + " one missed renewal");
    }
}
