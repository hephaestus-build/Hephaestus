package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public record SlackHistory(MessageHistory connections, Retention retention) {
    /** Slack can hide messages after 90 days. Allow one day for the difference between the two clocks. */
    public static final Duration VISIBLE_HISTORY = Duration.ofDays(89);

    public Instant cutoff(long workspaceId, Instant now) {
        Instant history = retention.historyCutoff(now);
        var days = connections.retentionDays(workspaceId);
        if (days.isEmpty()) return history;
        Instant limit = now.minus(days.getAsInt(), ChronoUnit.DAYS);
        return limit.isAfter(history) ? limit : history;
    }
}
