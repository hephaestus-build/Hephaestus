package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackAccess;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.LocalSlack;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Mentor's Slack messages over calls that belong to one test, which closes them here. */
public final class LocalSlackMessages extends SlackMessageService implements AutoCloseable {
    private final SlackCalls calls;

    public LocalSlackMessages(SlackAccess access, SlackCalls calls) {
        this(access, calls, EgressGuards.open());
    }

    public LocalSlackMessages(SlackAccess access, SlackCalls calls, OutboundEgressGuard guard) {
        this(access, calls, new SlackRateLimitTracker(new SimpleMeterRegistry()), guard);
    }

    public LocalSlackMessages(
            SlackAccess access, SlackCalls calls, SlackRateLimitTracker throttles, OutboundEgressGuard guard) {
        this(access, calls, throttles, guard, SlackTime.SYSTEM);
    }

    LocalSlackMessages(
            SlackAccess access,
            SlackCalls calls,
            SlackRateLimitTracker throttles,
            OutboundEgressGuard guard,
            SlackTime time) {
        super(access, calls, throttles, guard, new SlackMetrics(new SimpleMeterRegistry()), time);
        this.calls = calls;
    }

    @Override
    public void close() {
        LocalSlack.close(calls);
    }
}
