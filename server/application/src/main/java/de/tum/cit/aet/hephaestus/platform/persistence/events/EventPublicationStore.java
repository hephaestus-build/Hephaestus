package de.tum.cit.aet.hephaestus.platform.persistence.events;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.stereotype.Component;

/**
 * What Modulith does not offer on the event publication registry: the failed rows due for a retry after their backoff,
 * an attempt spent on a row without its delivery, and the open rows by listener. All use one failed-state predicate, so
 * the gauge counts what the retry skips.
 */
@Component
@WorkspaceAgnostic("The registry is shared. The handler binds the organization before it reads")
public class EventPublicationStore {

    /** The rows that a retry may take: failed, or open in the state that an older Modulith wrote. */
    private static final String FAILED = "(status = 'FAILED' OR (status IS NULL AND completion_date IS NULL))";

    private final JdbcTemplate jdbc;
    private final EventSerializer serializer;

    public EventPublicationStore(JdbcTemplate jdbc, EventSerializer serializer) {
        this.jdbc = jdbc;
        this.serializer = serializer;
    }

    /** One stored publication, as its columns hold it. */
    public record StoredPublication(
            UUID id,
            String serializedEvent,
            String eventType,
            String listenerId,
            Instant publicationDate,
            @Nullable Instant lastResubmissionDate,
            int completionAttempts,
            @Nullable String status,
            @Nullable Instant completionDate) {}

    /** The open publications of one listener: those exhausted, and the others still open past the overdue bound. */
    public record OpenPublications(String listenerId, long exhausted, long overdue) {}

    /**
     * The failed rows with attempts left whose backoff ended, the least recently tried first. The backoff counts from
     * the last attempt and doubles from {@code firstBackoff} up to {@code maxBackoff}. It applies before the batch
     * limit, and the database clock decides, so servers that take turns cannot retry a row early.
     *
     * @param publishedBefore only rows published before it, or null for any
     * @param limit the most rows, or -1 for all
     */
    public List<StoredPublication> failedDueForRetry(
            int maxAttempts,
            Duration firstBackoff,
            Duration maxBackoff,
            @Nullable Instant publishedBefore,
            long limit) {
        String sql = """
                SELECT id, serialized_event, event_type, listener_id, publication_date,
                       last_resubmission_date, completion_attempts, status, completion_date
                  FROM event_publication
                 WHERE %s AND organization_id = ?
                   AND completion_attempts < ?
                   AND COALESCE(last_resubmission_date, publication_date)
                       + make_interval(mins => LEAST(? * power(2, GREATEST(completion_attempts - 1, 0)), ?)::int)
                       < clock_timestamp()
                """.formatted(FAILED);
        var arguments = new ArrayList<Object>();
        arguments.add(OrganizationJobs.requireCurrent().id());
        arguments.add(maxAttempts);
        arguments.add(firstBackoff.toMinutes());
        arguments.add(maxBackoff.toMinutes());
        if (publishedBefore != null) {
            sql += " AND publication_date < ?";
            arguments.add(Timestamp.from(publishedBefore));
        }
        sql += " ORDER BY COALESCE(last_resubmission_date, publication_date), publication_date, id";
        if (limit != -1) {
            sql += " LIMIT ?";
            arguments.add(limit);
        }
        return jdbc.query(sql, (row, index) -> stored(row), arguments.toArray());
    }

    /** Check the unfinished publication in the same transaction that checks the owner's access. */
    public boolean hasOpenTransfer(Class<?> event, long workspace, long account) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS (
                    SELECT 1 FROM event_publication
                     WHERE organization_id = ? AND event_type = ? AND completion_date IS NULL
                       AND serialized_event::jsonb ->> 'workspace' = ?
                       AND ? IN (serialized_event::jsonb ->> 'source', serialized_event::jsonb ->> 'target')
                )
                """,
                Boolean.class,
                OrganizationJobs.requireCurrent().id(),
                event.getName(),
                Long.toString(workspace),
                Long.toString(account)));
    }

    /**
     * What a listener has yet to finish of these events, by the id of its publication. Each has the workspace in a field
     * of the name in this query.
     */
    public Map<UUID, Object> open(long workspace, List<Class<?>> events) {
        var types = events.stream().collect(Collectors.toMap(Class::getName, Function.identity()));
        var open = new LinkedHashMap<UUID, Object>();
        jdbc.query(
                """
                SELECT id, event_type, serialized_event FROM event_publication
                 WHERE organization_id = ? AND event_type = ANY (?) AND completion_date IS NULL
                   AND serialized_event::jsonb ->> 'workspaceId' = ?
                 ORDER BY publication_date, id
                """,
                (RowCallbackHandler) row -> open.put(
                        Objects.requireNonNull(row.getObject("id", UUID.class)),
                        serializer.deserialize(
                                Objects.requireNonNull(row.getString("serialized_event")),
                                Objects.requireNonNull(types.get(row.getString("event_type"))))),
                OrganizationJobs.requireCurrent().id(),
                types.keySet().toArray(String[]::new),
                Long.toString(workspace));
        return open;
    }

    /** A publication blocks evaluation from its source transaction until its listener finishes. */
    public List<String> incompleteIds() {
        return jdbc.query(
                "SELECT id FROM event_publication WHERE organization_id = ? AND completion_date IS NULL",
                (row, index) -> Objects.requireNonNull(row.getString("id")),
                OrganizationJobs.requireCurrent().id());
    }

    /**
     * Spends one attempt of a failed row without delivering it, so its backoff starts again. A row that another server
     * completed or took meanwhile is left alone: {@code attempts} is the count that the caller read.
     */
    public void spendAttempt(UUID id, int attempts) {
        jdbc.update(
                "UPDATE event_publication SET status = 'FAILED', completion_attempts = completion_attempts + 1,"
                        + " last_resubmission_date = clock_timestamp() WHERE organization_id = ? AND id = ? AND completion_attempts = ? AND "
                        + FAILED,
                OrganizationJobs.requireCurrent().id(),
                id,
                attempts);
    }

    /**
     * Counts the open rows by listener. It reads no payload, so it also counts a row whose event type an upgrade
     * removed. A failed row at {@code maxAttempts} is exhausted at once, however young; a running last attempt can
     * still end, so it is not.
     */
    public List<OpenPublications> openByListener(int maxAttempts, Duration overdueAfter) {
        String exhaustedRow = FAILED + " AND completion_attempts >= ?";
        String sql = """
                SELECT listener_id,
                       count(*) FILTER (WHERE %1$s) AS exhausted,
                       count(*) FILTER (WHERE NOT (%1$s)
                                          AND publication_date < clock_timestamp() - make_interval(mins => CAST(? AS integer)))
                           AS overdue
                  FROM event_publication
                 WHERE completion_date IS NULL
                 GROUP BY listener_id
                """.formatted(exhaustedRow);
        return jdbc.query(
                sql,
                (row, index) -> new OpenPublications(
                        Objects.requireNonNull(row.getString("listener_id")),
                        row.getLong("exhausted"),
                        row.getLong("overdue")),
                maxAttempts,
                maxAttempts,
                overdueAfter.toMinutes());
    }

    private static StoredPublication stored(ResultSet row) throws SQLException {
        return new StoredPublication(
                Objects.requireNonNull(row.getObject("id", UUID.class)),
                Objects.requireNonNull(row.getString("serialized_event")),
                Objects.requireNonNull(row.getString("event_type")),
                Objects.requireNonNull(row.getString("listener_id")),
                Objects.requireNonNull(row.getTimestamp("publication_date")).toInstant(),
                instant(row.getTimestamp("last_resubmission_date")),
                row.getInt("completion_attempts"),
                row.getString("status"),
                instant(row.getTimestamp("completion_date")));
    }

    private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
