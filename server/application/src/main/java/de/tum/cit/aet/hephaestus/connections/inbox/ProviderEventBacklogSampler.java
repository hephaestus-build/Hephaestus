package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.connection.StoredGauges;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventRepository.BacklogRow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import java.util.function.ToLongFunction;
import org.springframework.stereotype.Component;

/**
 * One query counts open and dead events by provider and gives the time of the newest dead letter. The age of a due
 * event starts at receipt. A lock wait starts with the first lock refusal and includes backoff and the next lease.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventBacklogSampler {

    private static final List<String> STATES = List.of("QUEUED", "LEASED", "DEAD");

    ProviderEventBacklogSampler(ProviderEventRepository events, StoredGauges gauges) {
        var read = gauges.read(ConnectionMetricNames.INTEGRATION_INBOX_BACKLOG, events::backlog);
        for (IntegrationKind kind : IntegrationKind.values()) {
            String provider = kind.path();
            for (String state : STATES) {
                read.gauge(
                        ConnectionMetricNames.INTEGRATION_INBOX_BACKLOG,
                        "Provider events that are queued, leased or dead, by provider and state",
                        Tags.of("provider", provider, "state", state),
                        rows -> rows.stream()
                                .filter(row -> row.getProvider().equals(provider)
                                        && row.getState().equals(state))
                                .mapToLong(BacklogRow::getEvents)
                                .sum());
            }
            Tags tags = Tags.of("provider", provider);
            read.gauge(
                    ConnectionMetricNames.INTEGRATION_INBOX_OLDEST_DUE_SECONDS,
                    "Age in seconds of the oldest due event outside a lock wait, or zero",
                    tags,
                    rows -> max(rows, provider, BacklogRow::getOldestDueSeconds));
            read.gauge(
                    ConnectionMetricNames.INTEGRATION_INBOX_OLDEST_LOCK_WAIT_SECONDS,
                    "Seconds since the first lock refusal in the oldest continuous wait, or zero",
                    tags,
                    rows -> max(rows, provider, BacklogRow::getOldestLockWaitSeconds));
            read.gauge(
                    ConnectionMetricNames.INTEGRATION_INBOX_NEWEST_DEAD_TIMESTAMP_SECONDS,
                    "Unix time when the newest dead letter in the inbox ended; 0 when there is none",
                    tags,
                    rows -> max(rows, provider, BacklogRow::getNewestDeadEpochSeconds));
        }
    }

    private static long max(List<BacklogRow> rows, String provider, ToLongFunction<BacklogRow> value) {
        return rows.stream()
                .filter(row -> row.getProvider().equals(provider))
                .mapToLong(value)
                .max()
                .orElse(0);
    }
}
