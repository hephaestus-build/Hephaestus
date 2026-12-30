package de.tum.cit.aet.hephaestus.delivery.action;

import org.springframework.beans.factory.annotation.Autowired;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The outbox backlog as gauges: actions that have not ended and that this build can decode, by kind and state, how long
 * the oldest due action of each kind has waited, and how long ago its oldest open action was admitted. It also measures
 * how long the oldest pending restore check has waited, and how many work-copy lanes wait for proof of an uncertain
 * write. A failed pass keeps the last values, so a
 * database blip does not read as an empty outbox.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The outbox backlog of the whole instance; its gauges name no workspace")
public class ActionBacklogSampler {

    private static final Logger log = LoggerFactory.getLogger(ActionBacklogSampler.class);
    /** The states of an action that has not ended. */
    private static final ActionState[] OPEN = {ActionState.ADMITTED, ActionState.EXECUTING};

    private final AgentActionRepository actions;
    private final ActionUncertainty uncertainty;
    private final ActionAdmission admission;
    private final Map<ActionKind, Map<ActionState, AtomicLong>> backlog = new HashMap<>();
    private final Map<ActionKind, AtomicLong> oldestDue = new HashMap<>();
    private final Map<ActionKind, AtomicLong> oldestOpen = new HashMap<>();
    private final AtomicLong oldestPendingCheck = new AtomicLong();
    private final AtomicLong blockedWorkLanes = new AtomicLong();
    private final AtomicLong oldestBlockedWork = new AtomicLong();
    private final Map<String, ActionKind> known = new HashMap<>();
    private final Counter failures;

    @Autowired
    ActionBacklogSampler(
            AgentActionRepository actions, ActionUncertainty uncertainty, ActionKinds kinds, MeterRegistry meters) {
        this(actions, uncertainty, List.copyOf(kinds.adapters()), meters);
    }

    ActionBacklogSampler(
            AgentActionRepository actions,
            ActionUncertainty uncertainty,
            List<ActionAdapter> adapters,
            MeterRegistry meters) {
        this.actions = actions;
        this.uncertainty = uncertainty;
        this.admission = ActionAdmission.of(adapters);
        // Every series exists from the start, so an alert on a backlog that is still empty has a series to read.
        for (ActionKind kind : adapters.stream().map(ActionAdapter::kind).toList()) {
            known.put(kind.name(), kind);
            Map<ActionState, AtomicLong> states = new EnumMap<>(ActionState.class);
            for (ActionState state : OPEN) {
                AtomicLong count = new AtomicLong();
                states.put(state, count);
                Gauge.builder(CoreMetrics.ACTION_BACKLOG, count, AtomicLong::get)
                        .description("Outbox actions that have not ended, by kind and state")
                        .tag("kind", kind.name())
                        .tag("state", state.name())
                        .register(meters);
            }
            backlog.put(kind, states);
            AtomicLong age = new AtomicLong();
            oldestDue.put(kind, age);
            Gauge.builder(CoreMetrics.ACTION_OLDEST_DUE_SECONDS, age, AtomicLong::get)
                    .description(
                            "Seconds since the oldest due outbox action of the kind became due; 0 when none is due")
                    .tag("kind", kind.name())
                    .register(meters);
            AtomicLong openAge = new AtomicLong();
            oldestOpen.put(kind, openAge);
            Gauge.builder(CoreMetrics.ACTION_OLDEST_OPEN_SECONDS, openAge, AtomicLong::get)
                    .description(
                            "Seconds since the oldest outbox action of the kind that has not ended was admitted; 0 when none is open")
                    .tag("kind", kind.name())
                    .register(meters);
        }
        Gauge.builder(CoreMetrics.RESTORE_CHECK_OLDEST_PENDING_SECONDS, oldestPendingCheck, AtomicLong::get)
                .description("Seconds since the oldest pending restore check started waiting; 0 when none is pending")
                .register(meters);
        failures = Counter.builder(CoreMetrics.ACTION_BACKLOG_SAMPLER_FAILURES)
                .description("Outbox backlog passes that failed; the gauges kept their last values")
                .register(meters);
        Gauge.builder(CoreMetrics.ACTION_WORK_COPY_BLOCKED_LANES, blockedWorkLanes, AtomicLong::get)
                .description("Target lanes with a due post or edit held by an uncertain write")
                .register(meters);
        Gauge.builder(CoreMetrics.ACTION_WORK_COPY_OLDEST_BLOCKED_SECONDS, oldestBlockedWork, AtomicLong::get)
                .description("Seconds since the oldest uncertain write that holds a due post or edit")
                .register(meters);
    }

    @Scheduled(fixedDelay = 30, initialDelay = 10, timeUnit = TimeUnit.SECONDS)
    public void sample() {
        try {
            Map<ActionKind, Map<ActionState, Long>> counts = new HashMap<>();
            Map<ActionKind, Long> ages = new HashMap<>();
            Map<ActionKind, Long> openAges = new HashMap<>();
            for (var row : actions.backlog(admission.json())) {
                ActionKind kind = Objects.requireNonNull(known.get(row.getKind()));
                counts.computeIfAbsent(kind, ignored -> new EnumMap<>(ActionState.class))
                        .put(ActionState.valueOf(row.getState()), row.getActions());
                ages.merge(kind, row.getOldestDueSeconds(), Math::max);
                openAges.merge(kind, row.getOldestOpenSeconds(), Math::max);
            }
            long pendingCheckAge = actions.oldestPendingCheckSeconds();
            var blocked = uncertainty.blockedWorkLanes();
            // Published only after the whole pass read, so no scrape sees a half-written outbox.
            backlog.forEach((kind, states) -> states.forEach((state, count) ->
                    count.set(counts.getOrDefault(kind, Map.of()).getOrDefault(state, 0L))));
            oldestDue.forEach((kind, age) -> age.set(ages.getOrDefault(kind, 0L)));
            oldestOpen.forEach((kind, age) -> age.set(openAges.getOrDefault(kind, 0L)));
            oldestPendingCheck.set(pendingCheckAge);
            blockedWorkLanes.set(blocked.lanes());
            oldestBlockedWork.set(blocked.oldestSeconds());
        } catch (RuntimeException e) {
            failures.increment();
            log.atWarn()
                    .addKeyValue("event.name", "action.backlog.sampler_failed")
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Outbox backlog pass failed; the gauges keep their last values");
        }
    }
}
