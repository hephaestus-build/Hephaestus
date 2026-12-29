package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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

    /** Only the participant and operational data. No message, conversation key or tool input. */
    @Query(value = """
        SELECT a.kind AS operation, a.state, a.hold_reason AS hold,
               CASE WHEN a.state='LEASED' THEN COALESCE(a.started_at,a.created_at) ELSE a.created_at END AS since,
               CASE WHEN a.state='LEASED' THEN a.lease_epoch ELSE a.lease_epoch+1 END AS attempt,
               usage.models, usage.tokens, usage.cost, person.display_name AS participant
        FROM agent_run a
        LEFT JOIN conversation_turn t ON t.workspace_id=a.workspace_id AND t.run_id=a.id
        LEFT JOIN account person ON person.id=t.account_id
        LEFT JOIN LATERAL (
          SELECT string_agg(DISTINCT e.model, ', ' ORDER BY e.model) AS models,
                 SUM(e.input_tokens+e.cache_read_tokens+e.cache_write_tokens+e.output_tokens) FILTER (WHERE e.call_state='ENDED') AS tokens,
                 SUM(e.cost_usd) FILTER (WHERE e.call_state='ENDED' AND e.pricing_state<>'UNPRICED') AS cost
          FROM llm_usage_event e WHERE e.workspace_id=a.workspace_id AND e.run_id=a.id
        ) usage ON true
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
