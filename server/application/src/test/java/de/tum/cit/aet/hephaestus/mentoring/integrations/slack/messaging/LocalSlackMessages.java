package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging;

import de.tum.cit.aet.hephaestus.actions.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.client.LocalSlack;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.metrics.SlackMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Mentor's Slack messages over calls that belong to one test, which closes them here. */
public final class LocalSlackMessages extends SlackMessageService implements AutoCloseable {
    private final SlackCalls calls;

    public LocalSlackMessages(MessageRequests access, SlackCalls calls) {
        this(access, calls, EgressGuards.open());
    }

    public LocalSlackMessages(MessageRequests access, SlackCalls calls, OutboundEgressGuard guard) {
        this(access, calls, guard, SlackTime.SYSTEM);
    }

    LocalSlackMessages(MessageRequests access, SlackCalls calls, OutboundEgressGuard guard, SlackTime time) {
        super(access, calls, guard, new SlackMetrics(new SimpleMeterRegistry()), time);
        this.calls = calls;
    }

    @Override
    public void close() {
        LocalSlack.close(calls);
    }
}
