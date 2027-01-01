package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventRepository.BacklogRow;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.platform.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.micrometer.core.instrument.Tags;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;
import org.springframework.stereotype.Component;

/**
 * One query counts open and failed events by provider and gives the time of the newest failed event. The age of a due
 * event starts at receipt. A lock wait starts with the first lock refusal and includes backoff and the next lease.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventBacklogSampler {

    private static final List<ProviderEventState> STATES =
            List.of(ProviderEventState.QUEUED, ProviderEventState.LEASED, ProviderEventState.DEAD);

    ProviderEventBacklogSampler(
            ProviderEventRepository events,
            StoredGauges gauges,
            List<ConnectableTool> tools,
            OrganizationJobs organizations) {
        var read = gauges.read(InboxMetricNames.BACKLOG, () -> {
            var rows = new ArrayList<>(InstallationWork.bind().call(events::backlog));
            for (var organization : organizations.active())
                rows.addAll(organization.bind().call(events::backlog));
            return rows;
        });
        for (IntegrationKind kind : tools.stream().map(ConnectableTool::kind).toList()) {
            String provider = kind.path();
            for (ProviderEventState state : STATES) {
                read.gauge(
                        InboxMetricNames.BACKLOG,
                        "Provider events that are queued, leased or failed, by provider and state",
                        Tags.of("provider", provider, "state", state.name()),
                        rows -> rows.stream()
                                .filter(row -> row.getProvider().equals(provider) && row.getState() == state)
                                .mapToLong(BacklogRow::getEvents)
                                .sum());
            }
            Tags tags = Tags.of("provider", provider);
            read.gauge(
                    InboxMetricNames.OLDEST_DUE_SECONDS,
                    "Age in seconds of the oldest due event that waits for no lock, or zero",
                    tags,
                    rows -> max(rows, provider, BacklogRow::getOldestDueSeconds));
            read.gauge(
                    InboxMetricNames.OLDEST_LOCK_WAIT_SECONDS,
                    "Seconds since the first lock refusal in the oldest continuous wait, or zero",
                    tags,
                    rows -> max(rows, provider, BacklogRow::getOldestLockWaitSeconds));
            read.gauge(
                    InboxMetricNames.NEWEST_FAILED_TIMESTAMP_SECONDS,
                    "Unix time when the newest failed event in the inbox ended; 0 when there is none",
                    tags,
                    rows -> max(rows, provider, BacklogRow::getNewestFailedEpochSeconds));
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
