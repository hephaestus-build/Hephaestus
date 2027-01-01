package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention;

import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.Retention;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public record SlackHistory(MessageHistory connections, Retention retention) {
    public Instant cutoff(long workspaceId, Instant now) {
        Instant history = retention.historyCutoff(now);
        var days = connections.retentionDays(workspaceId);
        if (days.isEmpty()) return history;
        Instant limit = now.minus(days.getAsInt(), ChronoUnit.DAYS);
        return limit.isAfter(history) ? limit : history;
    }
}
