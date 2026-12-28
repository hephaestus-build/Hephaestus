package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticesPurgeContributor;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceAdminService;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@ConditionalOnServerRole
@Service
@RequiredArgsConstructor
class ServerActivityService {

    private static final int WINDOW_DAYS = 7;

    private final WorkspaceAdminService workspaces;
    private final WorkspaceNoticesPurgeContributor notices;
    private final ItemEventTiming eventTiming;
    private final NamedParameterJdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final Clock clock;

    public ServerActivityDTO read() {
        var asOf = clock.instant();
        var teams = workspaces.listAll();
        var names =
                teams.stream().collect(Collectors.toMap(AdminWorkspaceViewDTO::id, AdminWorkspaceViewDTO::displayName));
        var from = asOf.truncatedTo(ChronoUnit.DAYS).minus(2 * WINDOW_DAYS, ChronoUnit.DAYS);
        var connectionFaults = faults(names, from, asOf);
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return Objects.requireNonNull(read.execute(ignored -> activity(asOf, teams, names, connectionFaults)));
    }

    private ServerActivityDTO activity(
            Instant asOf,
            List<AdminWorkspaceViewDTO> teams,
            Map<Long, String> names,
            List<ServerActivityDTO.ConnectionFault> connectionFaults) {
        var end = asOf.truncatedTo(ChronoUnit.DAYS);
        var current = end.minus(WINDOW_DAYS, ChronoUnit.DAYS);
        var previous = current.minus(WINDOW_DAYS, ChronoUnit.DAYS);
        var earliestEvent = asOf.minus(eventTiming.historyFor());
        var cohort = teams.stream()
                .filter(w -> w.memberCount() != null
                        && SmallCounts.enough(w.memberCount().people()))
                .map(AdminWorkspaceViewDTO::id)
                .toList();

        List<ServerActivityDTO.Day> days;
        var queue = new ServerActivityDTO.Queue(0L, 0L, 0L, null);
        var timing = new ServerActivityDTO.Timing(0L, null, null, null, null);
        List<ServerActivityDTO.BudgetStop> budgetStops = List.of();
        if (cohort.isEmpty()) {
            days = IntStream.range(0, 2 * WINDOW_DAYS)
                    .mapToObj(day -> new ServerActivityDTO.Day(previous.plus(day, ChronoUnit.DAYS), 0L, 0L, 0L, 0L))
                    .toList();
        } else {
            var params = window(previous, end).addValue("cohort", cohort).addValue("floor", SmallCounts.MINIMUM);
            days = jdbc.query(DAYS, params, (row, index) -> {
                var day = Objects.requireNonNull(time(row, "day"));
                return new ServerActivityDTO.Day(
                        day,
                        day.isBefore(earliestEvent) ? null : shown(row.getLong("incoming")),
                        shown(row.getLong("reviews")),
                        row.getLong("feedback") == 0 || SmallCounts.enough(row.getLong("recipients"))
                                ? shown(row.getLong("feedback"))
                                : null,
                        shown(row.getLong("budget")));
            });
            queue = Objects.requireNonNull(jdbc.queryForObject(QUEUE, params, (row, index) -> {
                long waiting = row.getLong("waiting");
                return new ServerActivityDTO.Queue(
                        shown(waiting),
                        shown(row.getLong("running")),
                        shown(row.getLong("held")),
                        SmallCounts.enough(waiting) ? time(row, "oldest") : null);
            }));
            var timingParams = window(current, end).addValue("cohort", cohort);
            timing = Objects.requireNonNull(jdbc.queryForObject(TIMING, timingParams, (row, index) -> {
                long samples = row.getLong("samples");
                if (!SmallCounts.enough(samples))
                    return new ServerActivityDTO.Timing(shown(samples), null, null, null, null);
                return new ServerActivityDTO.Timing(
                        samples,
                        row.getObject("median", Double.class),
                        row.getObject("queue_share", Double.class),
                        row.getObject("preparation_share", Double.class),
                        row.getObject("execution_share", Double.class));
            }));
            budgetStops = jdbc.query(BUDGET_STOPS, params, (row, index) -> {
                long id = row.getLong("workspace_id");
                return new ServerActivityDTO.BudgetStop(
                        Objects.requireNonNull(time(row, "day")), id, Objects.requireNonNull(names.get(id)));
            });
        }
        return new ServerActivityDTO(
                asOf,
                days.subList(WINDOW_DAYS, days.size()),
                days.subList(0, WINDOW_DAYS),
                connectionFaults,
                budgetStops,
                queue,
                timing);
    }

    private List<ServerActivityDTO.ConnectionFault> faults(Map<Long, String> names, Instant from, Instant to) {
        if (names.isEmpty()) return List.of();
        var connected = jdbc.queryForList(
                "SELECT DISTINCT workspace_id FROM connection WHERE workspace_id IN (:ids)",
                new MapSqlParameterSource("ids", names.keySet()),
                Long.class);
        // The notice read binds one workspace per transaction. Keep it outside the aggregate snapshot.
        return connected.stream()
                .flatMap(workspaceKey -> {
                    long id = Objects.requireNonNull(workspaceKey);
                    var name = Objects.requireNonNull(names.get(id));
                    return notices.list(id).stream()
                            .filter(n -> !n.openedAt().isAfter(to)
                                    && (n.closedAt() == null || n.closedAt().isAfter(from)))
                            .map(n -> new ServerActivityDTO.ConnectionFault(
                                    id, name, n.tool(), n.cause(), n.action(), n.openedAt(), n.closedAt()));
                })
                .sorted(Comparator.comparing(ServerActivityDTO.ConnectionFault::openedAt)
                        .thenComparingLong(ServerActivityDTO.ConnectionFault::workspaceId)
                        .thenComparing(ServerActivityDTO.ConnectionFault::kind)
                        .thenComparing(ServerActivityDTO.ConnectionFault::cause))
                .toList();
    }

    private static MapSqlParameterSource window(Instant from, Instant to) {
        return new MapSqlParameterSource()
                .addValue("from", from.atOffset(ZoneOffset.UTC))
                .addValue("to", to.atOffset(ZoneOffset.UTC));
    }

    private static @Nullable Instant time(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static @Nullable Long shown(long value) {
        return value == 0 || SmallCounts.enough(value) ? value : null;
    }

    // Fixed UTC buckets prevent a caller from moving a boundary to isolate one event.
    private static final String DAYS = """
            WITH calendar AS (
                SELECT generate_series(CAST(:from AS timestamptz), CAST(:to AS timestamptz) - interval '24 hours',
                    interval '24 hours') AS day
            ), arriving AS (
                SELECT date_trunc('day', occurred_at, 'UTC') AS day, count(*) AS total
                FROM item_event
                WHERE workspace_id IN (:cohort) AND found_by IN ('WEBHOOK', 'SYNC')
                  AND occurred_at >= :from AND occurred_at < :to GROUP BY 1
            ), finished AS (
                SELECT date_trunc('day', completed_at, 'UTC') AS day,
                       count(*) FILTER (WHERE status IN ('COMPLETE', 'PARTIAL')) AS total,
                       count(*) FILTER (WHERE stop_reason = 'BUDGET') AS budget
                FROM review
                WHERE workspace_id IN (:cohort) AND audience IN ('OPERATIONAL', 'TEAM') AND origin <> 'TRIAL'
                  AND completed_at >= :from AND completed_at < :to GROUP BY 1
            ), delivered AS (
                SELECT date_trunc('day', f.delivered_at, 'UTC') AS day, count(*) AS total,
                       count(DISTINCT f.person_account_id) AS recipients
                FROM feedback f
                JOIN review r ON r.workspace_id = f.workspace_id AND r.id = f.review_id
                WHERE f.workspace_id IN (:cohort) AND f.audience IN ('OPEN', 'TEAM')
                  AND r.audience IN ('OPERATIONAL', 'TEAM') AND r.origin <> 'TRIAL'
                  AND f.destination = 'ON_WORK' AND f.state = 'DELIVERED'
                  AND f.delivered_at >= :from AND f.delivered_at < :to GROUP BY 1
            )
            SELECT day, coalesce(arriving.total, 0) AS incoming, coalesce(finished.total, 0) AS reviews,
                   coalesce(delivered.total, 0) AS feedback, coalesce(delivered.recipients, 0) AS recipients,
                   coalesce(finished.budget, 0) AS budget
            FROM calendar LEFT JOIN arriving USING (day) LEFT JOIN finished USING (day)
                          LEFT JOIN delivered USING (day) ORDER BY day
            """;

    // A work item or recipient is never returned, even as the head of the queue.
    private static final String QUEUE = """
            SELECT count(*) FILTER (WHERE j.status = 'RUNNING') AS running,
                   count(*) FILTER (WHERE j.status = 'QUEUED' AND a.hold_reason IS DISTINCT FROM 'BUDGET') AS waiting,
                   count(*) FILTER (WHERE j.status = 'QUEUED' AND a.hold_reason = 'BUDGET') AS held,
                   min(j.submitted_at) FILTER
                       (WHERE j.status = 'QUEUED' AND a.hold_reason IS DISTINCT FROM 'BUDGET') AS oldest
              FROM review_job j
              JOIN review r ON r.workspace_id = j.workspace_id AND r.id = j.review_id
              JOIN agent_run a ON a.workspace_id = j.workspace_id AND a.id = j.run_id
             WHERE j.workspace_id IN (:cohort) AND r.audience IN ('OPERATIONAL', 'TEAM') AND r.origin <> 'TRIAL'
               AND j.status IN ('QUEUED', 'RUNNING')
            """;

    private static final String TIMING = """
            WITH sample AS (
                SELECT DISTINCT ON (r.workspace_id, r.id)
                       extract(epoch FROM j.started_at - j.submitted_at) AS wait,
                       extract(epoch FROM j.execution_started_at - j.started_at) AS preparation,
                       extract(epoch FROM j.completed_at - j.execution_started_at) AS execution
                FROM review_job j
                JOIN review r ON r.workspace_id = j.workspace_id AND r.id = j.review_id
                JOIN agent_run a ON a.workspace_id = j.workspace_id AND a.id = j.run_id
                WHERE j.workspace_id IN (:cohort) AND r.audience IN ('OPERATIONAL', 'TEAM') AND r.origin <> 'TRIAL'
                  AND r.status IN ('COMPLETE', 'PARTIAL') AND r.completed_at >= :from AND r.completed_at < :to
                  AND j.status = 'COMPLETED' AND a.attempt = 1
                  AND j.submitted_at <= j.started_at AND j.started_at <= j.execution_started_at
                  AND j.execution_started_at <= j.completed_at
                ORDER BY r.workspace_id, r.id, j.completed_at DESC, j.id
            )
            SELECT count(*) AS samples,
                   percentile_cont(0.5) WITHIN GROUP (ORDER BY wait + preparation + execution) AS median,
                   CAST(sum(wait) / nullif(sum(wait + preparation + execution), 0) AS double precision) AS queue_share,
                   CAST(sum(preparation) / nullif(sum(wait + preparation + execution), 0) AS double precision) AS preparation_share,
                   CAST(sum(execution) / nullif(sum(wait + preparation + execution), 0) AS double precision) AS execution_share
            FROM sample
            """;

    // If any part of a day is withheld, the displayed total carries no workspace breakdown for that day.
    private static final String BUDGET_STOPS = """
            WITH by_workspace AS (
                SELECT date_trunc('day', completed_at, 'UTC') AS day, workspace_id, count(*) AS total
                  FROM review
                 WHERE workspace_id IN (:cohort) AND audience IN ('OPERATIONAL', 'TEAM') AND origin <> 'TRIAL'
                   AND stop_reason = 'BUDGET' AND completed_at >= :from AND completed_at < :to GROUP BY 1, 2
            )
            SELECT day, workspace_id FROM by_workspace
             WHERE day NOT IN (SELECT day FROM by_workspace WHERE total < :floor)
             ORDER BY day, workspace_id
            """;
}
