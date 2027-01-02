package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import java.util.List;

/** Lets the tests beside the declaration run only the check for messages that Slack deleted. */
public final class SlackHistoryTestSupport {
    private SlackHistoryTestSupport() {}

    public static void checkOlder(
            SlackHistoryReconciler reconciler, MessageGrant connection, SlackMonitoredChannel channel, String floor) {
        reconciler.reconcileOlder(connection, List.of(channel), floor, null, () -> false);
    }
}
