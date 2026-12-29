package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface MentoringActivityRepository extends Repository<ConversationTurn, UUID> {
    @Query(value = """
        SELECT COUNT(DISTINCT t.account_id)
          FROM agent_run a JOIN conversation_turn t ON t.workspace_id=a.workspace_id AND t.run_id=a.id
         WHERE a.workspace_id=:ws AND a.kind IN ('TURN','ANSWER')
           AND a.created_at>=:start AND a.created_at<:end
        """, nativeQuery = true)
    long knownParticipants(long ws, Instant start, Instant end);

    String MENTORING_METADATA = """
        LEFT JOIN conversation_turn t ON t.workspace_id=a.workspace_id AND t.run_id=a.id
        LEFT JOIN account person ON person.id=t.account_id AND person.deleted_at IS NULL
        LEFT JOIN LATERAL (
          SELECT string_agg(DISTINCT e.model, ', ' ORDER BY e.model) AS models,
                 SUM(e.input_tokens+e.cache_read_tokens+e.cache_write_tokens+e.output_tokens) FILTER (WHERE e.call_state='ENDED') AS tokens,
                 CASE WHEN bool_or(e.pricing_state='UNPRICED') FILTER (WHERE e.call_state='ENDED')
                      THEN NULL ELSE SUM(e.cost_usd) FILTER (WHERE e.call_state='ENDED') END AS cost
          FROM llm_usage_event e WHERE e.workspace_id=a.workspace_id AND e.run_id=a.id
        ) usage ON true
        """;

    // Follow the Overview’s mentoring rows. Review composition counts as review work there.
    String MENTORING_RUNS = """
        WITH activity AS (
          SELECT a.id, a.workspace_id,
                 CASE WHEN q.audience='BOARD' THEN date_trunc('day',a.created_at,'UTC') ELSE a.created_at END AS created_at,
                 CASE WHEN q.audience IS DISTINCT FROM 'BOARD' THEN a.started_at END AS started_at,
                 CASE WHEN q.audience IS DISTINCT FROM 'BOARD' THEN a.ended_at END AS ended_at,
                 CASE WHEN a.kind='FEEDBACK' AND q.audience='OPERATIONAL' THEN q.id END AS review_id,
                 CASE WHEN a.kind IN ('TURN','ANSWER') THEN 'MESSAGE' ELSE 'REVIEW' END AS source,
                 CASE WHEN a.state='LEASED' THEN 'RUNNING' ELSE COALESCE(a.stop_reason,a.state) END AS status
          FROM agent_run a
          LEFT JOIN review_job j ON j.workspace_id=a.workspace_id AND (j.run_id=a.id OR j.handed_off_run_id=a.id)
          LEFT JOIN review q ON q.workspace_id=a.workspace_id AND q.id=coalesce(j.review_id,
            CASE WHEN a.kind='FEEDBACK' THEN (SELECT e.review_id FROM llm_usage_event e
                WHERE e.workspace_id=a.workspace_id AND e.run_id=a.id AND e.review_id IS NOT NULL LIMIT 1) END)
          WHERE a.workspace_id=:ws AND a.kind IN ('TURN','ANSWER','FEEDBACK')
            AND a.created_at>=:start AND a.created_at<:end AND q.kind IS DISTINCT FROM 'TRIAL'
        ), selected AS (
          SELECT * FROM activity WHERE (:source='ALL' OR source=:source) AND (:status='ALL' OR status=:status)
        )
        """;

    @Query(
            value = MENTORING_RUNS + """
        SELECT a.id, a.review_id AS "reviewId", a.source, a.status, a.created_at AS "createdAt", a.started_at AS "startedAt",
               a.ended_at AS "endedAt",
               COALESCE(person.display_name, (
                 SELECT string_agg(subject.display_name, ', ' ORDER BY subject.display_name, subject.id)
                 FROM account subject WHERE subject.deleted_at IS NULL AND subject.id IN (
                   SELECT held.account_id FROM review_item i
                   JOIN review_practice p ON p.workspace_id=i.workspace_id AND p.review_id=i.review_id AND p.practice_id=i.practice_id
                   JOIN LATERAL public.review_people(p.workspace_id,p.review_id) held ON held.role=p.about
                   WHERE i.workspace_id=a.workspace_id AND i.review_id=a.review_id AND i.state<>'WITHHELD'
                 )
               )) AS participant, usage.models, usage.cost
        FROM selected a
        """ + MENTORING_METADATA + """
        ORDER BY a.created_at DESC, a.id DESC
        """,
            countQuery = MENTORING_RUNS + " SELECT count(*) FROM selected",
            nativeQuery = true)
    Page<MentoringRow> mentoringRuns(
            long ws, Instant start, Instant end, String source, String status, Pageable pageable);

    interface MentoringRow {
        @Nullable
        UUID getReviewId();

        UUID getId();

        String getSource();

        String getStatus();

        Instant getCreatedAt();

        @Nullable
        Instant getStartedAt();

        @Nullable
        Instant getEndedAt();

        @Nullable
        String getParticipant();

        @Nullable
        String getModels();

        @Nullable
        BigDecimal getCost();
    }

    /** Only the participant and operational data. No message, conversation key or tool input. */
    @Query(value = """
        SELECT a.kind AS operation, a.state, a.hold_reason AS hold,
               CASE WHEN a.state='LEASED' THEN COALESCE(a.started_at,a.created_at) ELSE a.created_at END AS since,
               CASE WHEN a.state='LEASED' THEN a.lease_epoch ELSE a.lease_epoch+1 END AS attempt,
               usage.models, usage.tokens, usage.cost, person.display_name AS participant
        FROM agent_run a
        """ + MENTORING_METADATA + """
        WHERE a.workspace_id=:ws AND a.kind IN ('TURN','ANSWER','FEEDBACK') AND a.state IN ('QUEUED','LEASED')
        ORDER BY a.created_at,a.id
        """, nativeQuery = true)
    List<ActiveMentoring> activeMentoring(long ws);

    interface ActiveMentoring {
        String getOperation();

        String getState();

        Instant getSince();

        @Nullable
        String getHold();

        int getAttempt();

        @Nullable
        String getModels();

        @Nullable
        Long getTokens();

        @Nullable
        String getParticipant();

        @Nullable
        BigDecimal getCost();
    }
}
