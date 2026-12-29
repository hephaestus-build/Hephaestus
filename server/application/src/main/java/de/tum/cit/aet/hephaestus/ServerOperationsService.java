package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxProperties;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.platform.backup.BackupScheduleMonitor;
import de.tum.cit.aet.hephaestus.platform.persistence.DatabaseSizeMonitor;
import de.tum.cit.aet.hephaestus.platform.persistence.DatabaseVolumeProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStageDelay;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceAdminService;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
@Service
@RequiredArgsConstructor
class ServerOperationsService {
    private final WorkspaceAdminService workspaces;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectProvider<AgentSandboxes> sandboxes;
    private final ObjectProvider<SandboxProperties> capacity;
    private final DatabaseSizeMonitor database;
    private final DatabaseVolumeProperties volume;
    private final ObjectProvider<BackupScheduleMonitor> backups;
    private final LlmCallPoolProperties pools;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ServerOperationsDTO read(long reader) {
        var now = clock.instant();
        var teams = workspaces.listAll();
        var params = new MapSqlParameterSource()
                .addValue("reader", reader)
                .addValue("now", now.atOffset(ZoneOffset.UTC))
                .addValue("fresh", now.minus(pools.permitLease()).atOffset(ZoneOffset.UTC))
                .addValue("start", now.minus(6, ChronoUnit.HOURS).atOffset(ZoneOffset.UTC))
                .addValue(
                        "days",
                        now.truncatedTo(ChronoUnit.DAYS)
                                .minus(30, ChronoUnit.DAYS)
                                .atOffset(ZoneOffset.UTC))
                .addValue("ids", teams.stream().map(AdminWorkspaceViewDTO::id).toList());
        var stages = teams.isEmpty()
                ? Map.<Long, List<ServerOperationsDTO.Stage>>of()
                : grouped(STAGES, params, (row, index) -> {
                    var oldest = time(row, "since");
                    var usual = row.getObject("slow", Double.class);
                    return new ServerOperationsDTO.Stage(
                            row.getString("stage"),
                            row.getLong("active"),
                            oldest,
                            row.getObject("typical", Double.class),
                            usual,
                            ReviewStageDelay.delayed(now, oldest, usual));
                });
        var days = teams.isEmpty()
                ? Map.<Long, List<ServerOperationsDTO.ReviewDay>>of()
                : grouped(
                        DAYS,
                        params,
                        (row, index) -> new ServerOperationsDTO.ReviewDay(
                                Objects.requireNonNull(time(row, "day")),
                                row.getLong("requested"),
                                row.getLong("completed"),
                                row.getLong("failed"),
                                row.getObject("typical", Double.class),
                                row.getObject("wait", Double.class),
                                row.getBigDecimal("cost"),
                                row.getLong("calls"),
                                row.getLong("unmeasured")));
        var runtime = sandboxes.getIfAvailable();
        var limits = capacity.getIfAvailable();
        var backup = backups.getIfAvailable();
        var size = volume.volumeSize();
        return new ServerOperationsDTO(
                now,
                teams.isEmpty() ? List.of() : flows(teams, stages, days, params, now),
                days.getOrDefault(0L, List.of()),
                stages.getOrDefault(0L, List.of()),
                jdbc.query(
                        MODELS,
                        params,
                        (row, index) -> new ServerOperationsDTO.Model(
                                row.getObject("model_id", Long.class),
                                row.getString("name"),
                                row.getLong("calls"),
                                row.getLong("failed"),
                                row.getObject("typical", Double.class),
                                time(row, "last_failure"))),
                jdbc.query(
                        POOLS,
                        params,
                        (row, index) -> new ServerOperationsDTO.Pool(
                                row.getString("display_name"),
                                row.getLong("waiting"),
                                row.getLong("active"),
                                time(row, "oldest"))),
                teams.isEmpty()
                        ? List.of()
                        : jdbc.query(
                                INBOXES,
                                params,
                                (row, index) -> new ServerOperationsDTO.Inbox(
                                        row.getLong("workspace_id"),
                                        IntegrationKind.valueOf(row.getString("kind")),
                                        row.getLong("received"),
                                        row.getLong("pending"),
                                        row.getLong("failed"),
                                        time(row, "oldest"),
                                        row.getObject("typical", Double.class),
                                        time(row, "last_event"),
                                        time(row, "synced"))),
                runtime == null || limits == null
                        ? null
                        : new ServerOperationsDTO.Sandboxes(
                                runtime.live(AgentSandboxKind.REVIEW), limits.maxConcurrentContainers()),
                database.sizeBytes(),
                size == null ? null : size.toBytes(),
                backup == null ? null : backup.lastSuccess());
    }

    private List<ServerOperationsDTO.WorkspaceFlow> flows(
            List<AdminWorkspaceViewDTO> teams,
            Map<Long, List<ServerOperationsDTO.Stage>> stages,
            Map<Long, List<ServerOperationsDTO.ReviewDay>> days,
            MapSqlParameterSource params,
            Instant now) {
        var hours = grouped(
                HOURS,
                params,
                (row, index) -> new ServerOperationsDTO.Hour(
                        Objects.requireNonNull(time(row, "start_at")),
                        row.getLong("arrived"),
                        row.getLong("finished"),
                        row.getLong("failed"),
                        row.getLong("removed"),
                        row.getLong("open")));
        var holds = grouped(
                HOLDS,
                params,
                (row, index) -> new ServerOperationsDTO.Hold(
                        row.getString("reason"), row.getLong("amount"), time(row, "oldest")));
        var runs = grouped(RUNS, params, (row, index) -> {
            String hold = row.getString("hold_reason");
            String slug = row.getString("slug");
            String stage = row.getString("stage");
            Instant since = Objects.requireNonNull(time(row, "since"));
            boolean delayed = stages.getOrDefault(row.getLong("workspace_id"), List.of()).stream()
                    .anyMatch(timing ->
                            timing.stage().equals(stage) && ReviewStageDelay.delayed(now, since, timing.slow()));
            return new ServerOperationsDTO.Run(
                    ReviewKind.valueOf(row.getString("kind")),
                    stage,
                    since,
                    Objects.requireNonNull(time(row, "created_at")),
                    delayed,
                    hold == null ? null : AgentRunHold.valueOf(hold),
                    row.getInt("attempt"),
                    row.getBigDecimal("cost"),
                    slug == null ? null : new ServerOperationsDTO.QueueEntry(slug, row.getObject("id", UUID.class)));
        });
        var names = new HashMap<Long, String>();
        for (var team : teams) names.put(team.id(), team.displayName());
        return jdbc.query(LATEST, params, (row, index) -> {
            long id = row.getLong("workspace_id");
            return new ServerOperationsDTO.WorkspaceFlow(
                    id,
                    Objects.requireNonNull(names.get(id)),
                    row.getBoolean("assigned"),
                    time(row, "requested"),
                    time(row, "completed"),
                    time(row, "delivered"),
                    hours.getOrDefault(id, List.of()),
                    days.getOrDefault(id, List.of()),
                    stages.getOrDefault(id, List.of()),
                    holds.getOrDefault(id, List.of()),
                    runs.getOrDefault(id, List.of()));
        });
    }

    private <T> Map<Long, List<T>> grouped(String sql, MapSqlParameterSource params, RowMapper<T> mapper) {
        Map<Long, List<T>> rows = new HashMap<>();
        jdbc.query(sql, params, row -> {
            var group = rows.computeIfAbsent(row.getLong("workspace_id"), ignored -> new ArrayList<>());
            group.add(Objects.requireNonNull(mapper.mapRow(row, row.getRow() - 1)));
        });
        return rows;
    }

    private static @Nullable Instant time(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static final String LIVE_REVIEWS = """
        r.workspace_id IN (:ids) AND r.kind IN ('ITEM','SCAN') AND r.audience IN ('OPERATIONAL','PERSONAL') AND r.origin <> 'TRIAL'
        """;

    private static final String LATEST = """
        WITH latest AS (
            SELECT r.workspace_id, max(r.created_at) AS requested,
                   max(r.completed_at) FILTER (WHERE r.status IN ('COMPLETE','PARTIAL')) AS completed
              FROM review r WHERE %1$s GROUP BY 1
        ), sent AS (
            SELECT f.workspace_id, max(f.delivered_at) AS delivered
              FROM feedback f JOIN review r ON r.workspace_id=f.workspace_id AND r.id=f.review_id
             WHERE %1$s AND f.audience='OPEN' AND f.state='DELIVERED'
               AND f.destination='ON_WORK' GROUP BY 1
        )
        SELECT w.id AS workspace_id, requested, completed, delivered,
               EXISTS (SELECT FROM workspace_model_assignment m
                        WHERE m.workspace_id=w.id AND m.purpose='PRACTICE_REVIEW' AND m.enabled) AS assigned
          FROM workspace w LEFT JOIN latest ON latest.workspace_id=w.id LEFT JOIN sent ON sent.workspace_id=w.id
         WHERE w.id IN (:ids) ORDER BY w.display_name,w.id
        """.formatted(LIVE_REVIEWS);

    // Reconstruct each hour-end from the current open set and the changes after that boundary.
    private static final String HOURS = """
        WITH visible AS (
            SELECT r.workspace_id,r.created_at,r.completed_at,r.status FROM review r
             WHERE %s AND (r.created_at>:start OR r.completed_at>:start OR r.status IN ('QUEUED','RUNNING'))
        ), changes AS (
            SELECT workspace_id,ceil(extract(epoch FROM (t-CAST(:start AS timestamptz)))/3600)-1 AS slot,
                   count(*) FILTER (WHERE event='REQUEST') AS arrived,
                   count(*) FILTER (WHERE event IN ('COMPLETE','PARTIAL')) AS finished,
                   count(*) FILTER (WHERE event='FAILED') AS failed,
                   count(*) FILTER (WHERE event='CANCELLED') AS removed
              FROM visible v CROSS JOIN LATERAL (VALUES (v.created_at,'REQUEST'),(v.completed_at,v.status)) e(t,event)
             WHERE t>:start AND t<=:now GROUP BY 1,2
        ), buckets AS (
            SELECT w.id AS workspace_id,i,coalesce(arrived,0) AS arrived,coalesce(finished,0) AS finished,
                   coalesce(failed,0) AS failed,coalesce(removed,0) AS removed,coalesce(pending,0) AS pending
              FROM workspace w CROSS JOIN generate_series(0,5) i
              LEFT JOIN changes c ON c.workspace_id=w.id AND c.slot=i
              LEFT JOIN (SELECT workspace_id,count(*) AS pending FROM visible
                         WHERE status IN ('QUEUED','RUNNING') GROUP BY 1) p ON p.workspace_id=w.id
             WHERE w.id IN (:ids)
        )
        SELECT workspace_id, CAST(:start AS timestamptz)+i*interval '1 hour' AS start_at,arrived,finished,failed,removed,
               pending + coalesce(sum(finished+failed+removed-arrived) OVER
                   (PARTITION BY workspace_id ORDER BY i ROWS BETWEEN 1 FOLLOWING AND UNBOUNDED FOLLOWING),0) AS open
          FROM buckets ORDER BY workspace_id,i
        """.formatted(LIVE_REVIEWS);

    private static final String HOLDS = """
        SELECT workspace_id, reason, count(*) AS amount, min(occurred_at) AS oldest
          FROM review_occasion WHERE workspace_id IN (:ids) AND event_id IS NOT NULL AND state='WAITING'
           AND reason IN ('MODEL_UNAVAILABLE','REVIEW_MODEL_UNBOUND','BUDGET_EXHAUSTED','PRACTICES_DISABLED','WORKSPACE_INACTIVE')
         GROUP BY 1,2 ORDER BY oldest
        """;

    private static final String JOBS = """
        FROM review_job j JOIN review r ON j.workspace_id=r.workspace_id AND j.review_id=r.id
        JOIN agent_run a ON j.workspace_id=a.workspace_id AND j.run_id=a.id
        WHERE
        """ + LIVE_REVIEWS;

    private static final String ACTIVE = """
        SELECT j.workspace_id,j.id,j.review_id,r.kind,r.created_at,a.hold_reason,a.lease_epoch AS attempt,
               CASE WHEN j.status='QUEUED' THEN 'WAITING'
                    WHEN a.kind='REVIEW_COMPOSE' THEN 'FEEDBACK'
                    WHEN j.execution_started_at IS NULL THEN 'PREPARING' ELSE 'REVIEW' END AS stage,
               CASE WHEN j.status='QUEUED' THEN j.submitted_at
                    WHEN a.kind='REVIEW_COMPOSE' THEN j.started_at
                    ELSE coalesce(j.execution_started_at,j.started_at) END AS since
        """ + JOBS + """
        AND (j.status='QUEUED' OR (j.status='RUNNING' AND j.started_at IS NOT NULL))
        """;

    // The overall median is over the original spans, not over workspace medians.
    private static final String STAGES = """
        WITH active AS (%s), ended AS (
            SELECT j.workspace_id,a.kind,j.started_at,a.available_at,j.execution_started_at,j.completed_at
            %s AND j.status='COMPLETED' AND a.lease_epoch=1
               AND j.completed_at>CAST(:now AS timestamptz) - interval '720 hours' AND j.completed_at<=:now
        ), spans AS (
            SELECT workspace_id,stage,since,CAST(NULL AS numeric) AS seconds FROM active
            UNION ALL
            SELECT workspace_id,step,NULL,seconds FROM ended CROSS JOIN LATERAL (VALUES
                ('WAITING', extract(epoch FROM started_at-available_at)),
                ('PREPARING', CASE WHEN kind='REVIEW' THEN extract(epoch FROM execution_started_at-started_at) END),
                ('REVIEW', CASE WHEN kind='REVIEW' THEN extract(epoch FROM completed_at-execution_started_at) END),
                ('FEEDBACK', CASE WHEN kind='REVIEW_COMPOSE' THEN extract(epoch FROM completed_at-started_at) END)
            ) s(step,seconds) WHERE seconds>=0
        )
        SELECT coalesce(workspace_id,0) AS workspace_id,stage,count(since) AS active,min(since) AS since,
               CASE WHEN count(seconds)>=10 THEN percentile_cont(0.5) WITHIN GROUP (ORDER BY seconds) END AS typical,
               CASE WHEN count(seconds)>=10 THEN percentile_cont(0.9) WITHIN GROUP (ORDER BY seconds) END AS slow
          FROM spans GROUP BY GROUPING SETS ((workspace_id,stage),(stage))
        """.formatted(ACTIVE, JOBS);

    private static final String RUNS = """
        WITH active AS (%s), ranked AS (
            SELECT *,row_number() OVER (PARTITION BY workspace_id,stage ORDER BY since,id) AS position FROM active
        )
        SELECT q.*, (
            SELECT w.slug FROM workspace w JOIN membership m ON m.workspace_id=w.id
             WHERE w.id=q.workspace_id AND w.status='ACTIVE' AND m.account_id=:reader
               AND m.left_at IS NULL AND m.role IN ('OWNER','ADMIN')
        ) AS slug, (
            SELECT sum(%s) FROM llm_usage_event e WHERE e.workspace_id=q.workspace_id AND e.review_id=q.review_id
        ) AS cost FROM ranked q WHERE position<=5 ORDER BY since,id
        """.formatted(ACTIVE, LlmUsageEventRepository.CONFIRMED);

    // Independent event streams prevent a review with several jobs or calls from multiplying the other totals.
    private static final String DAYS = """
        WITH events AS (
            SELECT r.workspace_id,event_at,event,span,CAST(NULL AS numeric) AS wait,CAST(NULL AS numeric) AS cost,CAST(NULL AS int) AS calls,CAST(NULL AS int) AS unmeasured
              FROM review r CROSS JOIN LATERAL (VALUES
                 (r.created_at,'REQUEST',NULL),
                 (r.completed_at,r.status,extract(epoch FROM r.completed_at-r.created_at))
              ) point(event_at,event,span)
             WHERE %1$s AND (r.created_at>=:days OR r.completed_at>=:days)
            UNION ALL
            SELECT j.workspace_id,j.started_at,'JOB',NULL,extract(epoch FROM j.started_at-a.available_at),NULL,NULL,NULL
              %2$s AND j.started_at>=:days AND a.lease_epoch=1
            UNION ALL
            SELECT e.workspace_id,e.occurred_at,'CALL',NULL,NULL,%3$s,e.total_calls,
                   CASE WHEN %4$s OR %5$s THEN 1 ELSE 0 END
              FROM llm_usage_event e WHERE e.workspace_id IN (:ids) AND e.funding_source='INSTANCE' AND e.occurred_at>=:days
        )
        SELECT coalesce(workspace_id,0) AS workspace_id,date_trunc('day', event_at, 'UTC') AS day,
               count(*) FILTER (WHERE event='REQUEST') AS requested,
               count(*) FILTER (WHERE event IN ('COMPLETE','PARTIAL')) AS completed,
               count(*) FILTER (WHERE event='FAILED') AS failed,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY span)
                   FILTER (WHERE event IN ('COMPLETE','PARTIAL') AND span>=0) AS typical,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY wait) FILTER (WHERE wait>=0) AS wait,
               coalesce(sum(cost),0) AS cost,coalesce(sum(calls),0) AS calls,coalesce(sum(unmeasured),0) AS unmeasured
          FROM events WHERE event_at>=:days AND event_at<=:now
         GROUP BY GROUPING SETS ((workspace_id,day),(day)) ORDER BY day
        """.formatted(
                    LIVE_REVIEWS,
                    JOBS,
                    LlmUsageEventRepository.CONFIRMED,
                    LlmUsageEventRepository.BOUNDED,
                    LlmUsageEventRepository.UNKNOWN);

    private static final String MODELS = """
        SELECT m.id AS model_id,coalesce(m.display_name,e.model,'Unknown model') AS name,
               sum(e.total_calls) AS calls,count(*) FILTER (WHERE e.call_failure IS NOT NULL) AS failed,
               max(e.failed_at) AS last_failure,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM e.ended_at-e.started_at))
                  FILTER (WHERE e.call_state='ENDED' AND e.total_calls=1 AND e.ended_at>=e.started_at) AS typical
          FROM llm_usage_event e LEFT JOIN llm_model m ON m.id=e.applied_instance_model_id
         WHERE e.funding_source='INSTANCE' AND e.payer_account_id IS NULL
           AND e.occurred_at>:start AND e.occurred_at<=:now AND e.total_calls>0
         GROUP BY 1,2 ORDER BY failed DESC,calls DESC,name
        """;

    private static final String POOLS = """
        SELECT p.display_name,count(*) FILTER (WHERE q.state='WAITING') AS waiting,
               count(*) FILTER (WHERE q.state='ACTIVE') AS active,
               min(q.acquired_at) FILTER (WHERE q.state='WAITING') AS oldest
          FROM llm_call_permit q JOIN llm_call_pool p ON p.id=q.pool_id
         WHERE q.state IN ('WAITING','ACTIVE') AND q.renewed_at>=:fresh
         GROUP BY p.id,p.display_name ORDER BY waiting DESC,p.display_name
        """;

    private static final String INBOXES = """
        WITH tools AS (
            SELECT c.workspace_id,c.kind,max(a.last_event_at) AS last_event
              FROM connection c LEFT JOIN connection_activity a ON a.workspace_id=c.workspace_id AND a.connection_id=c.id
             WHERE c.workspace_id IN (:ids) GROUP BY 1,2
        ), syncs AS (
            SELECT workspace_id,kind,max(finished_at) AS synced FROM sync_job
             WHERE workspace_id IN (:ids) AND status IN ('SUCCEEDED','SUCCEEDED_WITH_WARNINGS') GROUP BY 1,2
        ), events AS (
            SELECT workspace_id,upper(provider) AS kind,count(*) FILTER (WHERE received_at>:start) AS received,
                   count(*) FILTER (WHERE state IN ('QUEUED','LEASED')) AS pending,
                   count(*) FILTER (WHERE state='DEAD') AS failed,
                   min(received_at) FILTER (WHERE state IN ('QUEUED','LEASED')) AS oldest,
                   percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM ended_at-received_at))
                       FILTER (WHERE state='DONE' AND received_at>:start AND ended_at>=received_at) AS typical
              FROM provider_event WHERE workspace_id IN (:ids) AND (received_at>:start OR state<>'DONE')
             GROUP BY 1,2
        )
        SELECT workspace_id,kind,coalesce(received,0) AS received,coalesce(pending,0) AS pending,
               coalesce(failed,0) AS failed,oldest,typical,last_event,synced
          FROM tools FULL JOIN events USING (workspace_id,kind) LEFT JOIN syncs USING (workspace_id,kind)
         ORDER BY kind,workspace_id
        """;
}
