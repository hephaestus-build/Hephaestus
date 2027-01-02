package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Tells a message that a person wrote for an earlier Slack connection, which the current one never answers. */
public final class EarlierConnection {
    private static final Logger log = LoggerFactory.getLogger(EarlierConnection.class);

    /** Slack dates the message and this server dates the activation, and the two clocks are not the same. */
    private static final Duration CLOCK_DIFFERENCE = Duration.ofSeconds(5);

    private EarlierConnection() {}

    /**
     * @param ts when Slack says that the person wrote. A missing or malformed one belongs to no current connection
     * @param activated when the current connection became active
     */
    public static boolean owns(@Nullable String ts, Instant activated) {
        return !SlackTs.isAfter(ts, activated.minus(CLOCK_DIFFERENCE));
    }

    /** The person sees no reason, so the log tells the operator why the message gets no answer. */
    public static void logNotAnswered(long workspaceId) {
        log.atInfo()
                .addKeyValue("event.name", "slack.message_not_answered")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .addKeyValue("slack.message.reason", "EARLIER_CONNECTION")
                .log("A Slack message arrived for an earlier connection; not answered");
    }
}
