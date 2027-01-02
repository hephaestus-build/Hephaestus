package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The outbox backlog as gauges: actions that have not ended and that this server can run, by kind and state, how long
 * the oldest due action of each kind has waited, and how long ago its oldest open action was admitted. It also measures
 * how long the oldest pending restore check has waited, and how many work-copy lanes wait for proof of an uncertain
 * write. A failed read keeps the last values, so a database blip does not read as an empty outbox.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The outbox backlog of the whole instance; its gauges name no workspace")
public class ActionBacklogSampler {

    /** The states of an action that has not ended. */
    private static final ActionState[] OPEN = {ActionState.ADMITTED, ActionState.EXECUTING};

    private final AgentActionRepository actions;
    private final ActionUncertainty uncertainty;
    private final ActionKinds kinds;
    private final Counter failures;

    /** What one organization's outbox holds. */
    private record Outbox(List<AgentActionRepository.BacklogRow> rows, ActionUncertainty.BlockedWorkLanes blocked) {}

    ActionBacklogSampler(
            AgentActionRepository actions,
            ActionUncertainty uncertainty,
            ActionKinds kinds,
            MeterRegistry meters,
            StoredGauges gauges,
            OrganizationJobs organizations) {
        this.actions = actions;
        this.uncertainty = uncertainty;
        this.kinds = kinds;
        failures = Counter.builder(CoreMetrics.ACTION_BACKLOG_SAMPLER_FAILURES)
                .description("Outbox backlog passes that failed; the gauges kept their last values")
                .register(meters);
        var outboxes = gauges.rows(CoreMetrics.ACTION_BACKLOG, this::outbox);
        for (String name : kinds.names()) {
            ActionKind kind = kinds.of(name);
            for (ActionState state : OPEN) {
                outboxes.gauge(
                        CoreMetrics.ACTION_BACKLOG,
                        "Outbox actions that have not ended, by kind and state",
                        Tags.of("kind", name, "state", state.name()),
                        all -> rows(all, kind)
                                .filter(row -> ActionState.valueOf(row.getState()) == state)
                                .mapToLong(AgentActionRepository.BacklogRow::getActions)
                                .sum());
            }
            outboxes.gauge(
                    CoreMetrics.ACTION_OLDEST_DUE_SECONDS,
                    "Seconds since the oldest due outbox action of the kind became due; 0 when none is due",
                    Tags.of("kind", name),
                    all -> rows(all, kind)
                            .mapToLong(AgentActionRepository.BacklogRow::getOldestDueSeconds)
                            .max()
                            .orElse(0));
            outboxes.gauge(
                    CoreMetrics.ACTION_OLDEST_OPEN_SECONDS,
                    "Seconds since the oldest outbox action of the kind that has not ended was admitted; 0 when none is open",
                    Tags.of("kind", name),
                    all -> rows(all, kind)
                            .mapToLong(AgentActionRepository.BacklogRow::getOldestOpenSeconds)
                            .max()
                            .orElse(0));
        }
        // A restore holds the whole installation, so a check of a suspended organization counts too.
        gauges.read(
                        CoreMetrics.RESTORE_CHECK_OLDEST_PENDING_SECONDS,
                        () -> organizations.all().stream()
                                .mapToLong(organization -> organization.bind().call(actions::oldestPendingCheckSeconds))
                                .max()
                                .orElse(0))
                .gauge(
                        CoreMetrics.RESTORE_CHECK_OLDEST_PENDING_SECONDS,
                        "Seconds since the oldest pending restore check started waiting; 0 when none is pending",
                        Tags.empty(),
                        Long::doubleValue);
        outboxes.gauge(
                CoreMetrics.ACTION_WORK_COPY_BLOCKED_LANES,
                "Target lanes with a due post or edit held by an uncertain write",
                Tags.empty(),
                all -> all.stream()
                        .mapToLong(outbox -> outbox.blocked().lanes())
                        .sum());
        outboxes.gauge(
                CoreMetrics.ACTION_WORK_COPY_OLDEST_BLOCKED_SECONDS,
                "Seconds since the oldest uncertain write that holds a due post or edit",
                Tags.empty(),
                all -> all.stream()
                        .mapToLong(outbox -> outbox.blocked().oldestSeconds())
                        .max()
                        .orElse(0));
    }

    private Stream<AgentActionRepository.BacklogRow> rows(List<Outbox> outboxes, ActionKind kind) {
        return outboxes.stream()
                .flatMap(outbox -> outbox.rows().stream())
                .filter(row -> kinds.of(row.getKind()).equals(kind));
    }

    private List<Outbox> outbox() {
        try {
            return List.of(
                    new Outbox(actions.backlog(kinds.names().toArray(String[]::new)), uncertainty.blockedWorkLanes()));
        } catch (RuntimeException e) {
            failures.increment();
            throw e;
        }
    }
}
