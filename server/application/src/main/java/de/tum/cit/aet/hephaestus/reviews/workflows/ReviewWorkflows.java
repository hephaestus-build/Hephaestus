package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The Workflows of each Review of work, and how each of them ended. A trial has none. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewWorkflows {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** @param reason why it has no answer, or what its answers leave open */
    public record Selected(
            String key,
            long versionId,
            ReviewWorkflowState state,
            @Nullable String reason) {}

    /** A Workflow that an open Review of the item still has to answer. */
    public record Waiting(
            String key,
            UUID reviewId,
            boolean queued,
            boolean byEvent,
            @Nullable Instant startedAt) {}

    /** A Workflow that a Review of an item left without an answer, and when that Review was asked for. */
    public record Owed(String key, Instant askedAt) {}

    public record Answered(String key, long versionId, Instant startedAt) {}

    public void add(
            long workspaceId,
            UUID reviewId,
            String key,
            long versionId,
            ReviewMethod method,
            @Nullable String withheld) {
        jdbc.sql("""
                INSERT INTO reviews.review_workflow
                  (workspace_id,review_id,workflow_key,workflow_version_id,state,reason,method)
                VALUES (:workspace,:review,:key,:version,
                  CASE WHEN CAST(:reason AS text) IS NULL THEN 'OPEN' ELSE 'WITHHELD' END,:reason,CAST(:method AS jsonb))
                """)
                .param("workspace", workspaceId)
                .param("review", reviewId)
                .param("key", key)
                .param("version", versionId)
                .param("reason", withheld)
                .param("method", json.writeValueAsString(method))
                .update();
    }

    @Transactional(readOnly = true)
    public List<Selected> of(long workspaceId, UUID reviewId) {
        return read(workspaceId, List.of(reviewId)).getOrDefault(reviewId, List.of());
    }

    /** The Workflows of each Review that has some. */
    @Transactional(readOnly = true)
    public Map<UUID, List<Selected>> of(long workspaceId, Collection<UUID> reviews) {
        return read(workspaceId, reviews);
    }

    private Map<UUID, List<Selected>> read(long workspaceId, Collection<UUID> reviews) {
        if (reviews.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                SELECT review_id,workflow_key,workflow_version_id,state,reason FROM reviews.review_workflow
                WHERE workspace_id=:workspace AND review_id IN (:reviews) ORDER BY workflow_key
                """)
                .param("workspace", workspaceId)
                .param("reviews", reviews)
                .query((row, _) -> Map.entry(row.getObject("review_id", UUID.class), selected(row)))
                .stream()
                .collect(Collectors.groupingBy(
                        Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
    }

    private static Selected selected(ResultSet row) throws SQLException {
        return new Selected(
                row.getString("workflow_key"),
                row.getLong("workflow_version_id"),
                ReviewWorkflowState.valueOf(row.getString("state")),
                row.getString("reason"));
    }

    /** The first method of each Review that uses a model. The Workflows of one Review freeze their models together. */
    @Transactional(readOnly = true)
    public Map<UUID, ReviewMethod> methodsWithModel(long workspaceId, Collection<UUID> reviews) {
        if (reviews.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                SELECT DISTINCT ON (review_id) review_id,method FROM reviews.review_workflow
                WHERE workspace_id=:workspace AND review_id IN (:reviews) AND jsonb_array_length(method->'models')>0
                ORDER BY review_id,workflow_key
                """)
                .param("workspace", workspaceId)
                .param("reviews", reviews)
                .query((row, _) -> Map.entry(
                        row.getObject("review_id", UUID.class),
                        json.readValue(row.getString("method"), ReviewMethod.class)))
                .stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public @Nullable ReviewMethod method(long workspaceId, UUID reviewId, String key) {
        return jdbc.sql("""
                SELECT method FROM reviews.review_workflow
                WHERE workspace_id=:workspace AND review_id=:review AND workflow_key=:key
                """)
                .param("workspace", workspaceId)
                .param("review", reviewId)
                .param("key", key)
                .query((row, _) -> json.readValue(row.getString("method"), ReviewMethod.class))
                .optional()
                .orElse(null);
    }

    /** @param open why its answers leave something open, or null */
    public void answer(long workspaceId, UUID reviewId, String key, @Nullable String open) {
        end(workspaceId, reviewId, key, ReviewWorkflowState.ANSWERED, open);
    }

    /** @return whether it had no end yet */
    public boolean withhold(long workspaceId, UUID reviewId, String key, String reason) {
        return end(workspaceId, reviewId, key, ReviewWorkflowState.WITHHELD, reason) > 0;
    }

    /** Ends each Workflow of the Review that has no end yet. */
    public void withholdOpen(long workspaceId, UUID reviewId, String reason) {
        end(workspaceId, reviewId, null, ReviewWorkflowState.WITHHELD, reason);
    }

    private int end(
            long workspaceId, UUID reviewId, @Nullable String key, ReviewWorkflowState state, @Nullable String reason) {
        return jdbc.sql("""
                UPDATE reviews.review_workflow SET state=:state,reason=:reason
                WHERE workspace_id=:workspace AND review_id=:review AND state='OPEN'
                  AND (CAST(:key AS text) IS NULL OR workflow_key=:key)
                """)
                .param("workspace", workspaceId)
                .param("review", reviewId)
                .param("key", key)
                .param("state", state.name())
                .param("reason", reason)
                .update();
    }

    /** Records the build of the runtime that started the Review in each method that it can use. */
    public void builtBy(long workspaceId, UUID reviewId, String build) {
        jdbc.sql("""
                UPDATE reviews.review_workflow SET method=jsonb_set(method,'{engineBuild}',to_jsonb(CAST(:build AS text)))
                WHERE workspace_id=:workspace AND review_id=:review
                """)
                .param("workspace", workspaceId)
                .param("review", reviewId)
                .param("build", build)
                .update();
    }

    public List<Waiting> waiting(long workspaceId, long itemId) {
        return jdbc.sql("""
                SELECT w.workflow_key,r.id,r.status='QUEUED' AS queued,r.origin='EVENT' AS by_event,
                  CAST(r.checks->>'startedAt' AS timestamptz) AS started_at
                FROM reviews.review_workflow w JOIN review r ON r.id=w.review_id AND r.workspace_id=w.workspace_id
                WHERE w.workspace_id=:workspace AND r.item_id=:item AND w.state='OPEN' AND r.kind='ITEM'
                  AND r.status IN ('QUEUED','RUNNING')
                """)
                .param("workspace", workspaceId)
                .param("item", itemId)
                .query((row, _) -> {
                    var started = row.getObject("started_at", OffsetDateTime.class);
                    return new Waiting(
                            row.getString("workflow_key"),
                            row.getObject("id", UUID.class),
                            row.getBoolean("queued"),
                            row.getBoolean("by_event"),
                            started == null ? null : started.toInstant());
                })
                .list();
    }

    /**
     * Each Workflow that the newest Review of the item withheld for one of {@code reasons}. An ordinary cancellation
     * leaves the decision before it in force. An erasure and the stop by an administrator end what the work is owed.
     * What an older Review handed over as {@code REPLACED} stays owed when the Review that took it over failed, or
     * withheld it because a review setting changed: that Review never answered it.
     *
     * @param version only what this version of the item is owed, or null
     */
    public List<Owed> owed(
            long workspaceId,
            long itemId,
            @Nullable String version,
            Collection<String> reasons,
            Collection<String> deliberate) {
        return jdbc.sql("""
                SELECT ranked.workflow_key,ranked.created_at FROM (
                  SELECT w.workflow_key,w.state,w.reason,r.item_version,r.created_at,
                    row_number() OVER newest AS newest_rank,
                    lead(w.state) OVER newest AS before_state,lead(w.reason) OVER newest AS before_reason
                  FROM reviews.review_workflow w JOIN review r ON r.id=w.review_id AND r.workspace_id=w.workspace_id
                  WHERE w.workspace_id=:workspace AND r.item_id=:item AND r.kind='ITEM'
                    AND (w.reason IS DISTINCT FROM 'CANCELLED'
                      OR r.stop_reason IN ('PERSON_DATA_ERASED','CANCELLED_BY_ADMIN'))
                  WINDOW newest AS (PARTITION BY w.workflow_key ORDER BY r.created_at DESC,r.id DESC)
                ) ranked WHERE ranked.newest_rank=1 AND ranked.state='WITHHELD' AND ranked.reason<>'CANCELLED'
                  AND (CAST(:version AS text) IS NULL OR ranked.item_version=:version)
                  AND (ranked.reason IN (:reasons)
                    OR ((ranked.reason='STALE_ROLLOUT_REVISION' OR ranked.reason NOT IN (:deliberate))
                      AND ranked.before_state='WITHHELD' AND ranked.before_reason='REPLACED'
                      AND ranked.before_reason IN (:reasons)))
                """)
                .param("workspace", workspaceId)
                .param("item", itemId)
                .param("version", version)
                .param("reasons", reasons)
                .param("deliberate", deliberate)
                .query((row, _) -> new Owed(
                        row.getString("workflow_key"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** The newest Review that answered each Workflow about the item. */
    public List<Answered> newestAnswered(long workspaceId, long itemId) {
        return jdbc.sql("""
                SELECT DISTINCT ON (w.workflow_key) w.workflow_key,w.workflow_version_id,r.created_at
                FROM reviews.review_workflow w JOIN review r ON r.id=w.review_id AND r.workspace_id=w.workspace_id
                WHERE w.workspace_id=:workspace AND r.item_id=:item AND r.kind='ITEM' AND w.state='ANSWERED'
                ORDER BY w.workflow_key,r.created_at DESC,r.id DESC
                """)
                .param("workspace", workspaceId)
                .param("item", itemId)
                .query((row, _) -> new Answered(
                        row.getString("workflow_key"),
                        row.getLong("workflow_version_id"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /**
     * Whether later Reviews of the item take over each Workflow that this one still has to answer: they answered it, or
     * they can still answer it. A later Review that ended without an answer takes nothing over.
     */
    public boolean takenOver(long workspaceId, UUID reviewId) {
        return jdbc.sql("""
                SELECT count(*)>0 AND bool_and(EXISTS (
                  SELECT FROM review r JOIN reviews.review_workflow n ON n.workspace_id=r.workspace_id AND n.review_id=r.id
                  WHERE r.workspace_id=o.workspace_id AND r.item_id=o.item_id AND r.kind='ITEM' AND r.id<>o.id
                    AND r.ordered_at>o.ordered_at AND r.status<>'CANCELLED' AND n.workflow_key=w.workflow_key
                    AND (n.state='ANSWERED' OR n.state='OPEN' AND r.status IN ('QUEUED','RUNNING'))))
                FROM review o JOIN reviews.review_workflow w ON w.workspace_id=o.workspace_id AND w.review_id=o.id
                WHERE o.workspace_id=:workspace AND o.id=:review AND w.state='OPEN'
                """)
                .param("workspace", workspaceId)
                .param("review", reviewId)
                .query(Boolean.class)
                .single();
    }
}
