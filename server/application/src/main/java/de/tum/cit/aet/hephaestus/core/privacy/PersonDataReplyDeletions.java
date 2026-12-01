package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The replies that a person's erasure deletes in Slack (#5447), kept on the request: which ones its admission froze, what
 * each delete came to, and which ones an administrator resolved. The erasure reads this record, never the live rows
 * that named a reply, so a disconnect, a retention or a source erasure during the wait changes nothing it decides.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataReplyDeletions {
    static final String KEY_PREFIX = "erasure-reply:";
    /** How long a waiting request rests between two cheap checks of its deletes. */
    static final Duration CHECK_AGAIN = Duration.ofSeconds(30);
    /** The bounded retry: every "not now" ends 24 hours after the first delete. */
    static final Duration LIMIT = Duration.ofHours(24);
    /** The cap is {@link #LIMIT}; this only keeps the outbox from ending the action first. */
    private static final int MAX_ATTEMPTS = 1_000;

    private final JdbcTemplate jdbc;
    private final AgentActions actions;
    private final ObjectMapper mapper;

    /** What the erasure step of the frozen replies does on this pass. */
    enum Gate {
        /** Every frozen reply is gone, or an administrator resolved it. */
        READY,
        /** A delete may still run. */
        WAITING,
        /** Every delete ended, and one reply is neither gone nor resolved. */
        NEEDS_ADMINISTRATOR
    }

    /** One frozen reply as the request records it. */
    record Reply(long workspaceId, String locator, @Nullable Outcome outcome, @Nullable Instant resolvedAt) {
        boolean removed() {
            return outcome != null && outcome.removed();
        }

        /** The delete ended, the reply may still be in Slack, and nobody has resolved it yet. */
        boolean needsAdministrator() {
            return outcome != null && !outcome.removed() && resolvedAt == null;
        }
    }

    /** The payload of a {@link ActionKind#SLACK_REPLY_DELETE} action: the reply record, and nothing about the reply. */
    record Payload(UUID reply) {}

    /** The reply that an action deletes, as its attempt starts. */
    record Attempt(long workspaceId, String locator, Instant deadline, Instant now) {}

    /**
     * Records the frozen replies, enqueues one delete for each that has no outcome yet, and says what the erasure step
     * does. Runs under the request lock in the step's transaction: the request row, then the outbox action, then the
     * erasure's feedback (`transactions.mdx` § 6). A recovery run enqueues nothing, because no outbox runs during it: a
     * reply that is not gone needs the manifest's resolution.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Gate gate(UUID request, PersonDataSelection frozen, boolean recovery, boolean manifestResolved) {
        for (var row : frozen.rows()) {
            long workspace = Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id")));
            String locator = Objects.requireNonNull(row.columns().get("locator"));
            jdbc.update(
                    "INSERT INTO person_data_reply_deletion(id,request_id,workspace_id,locator,created_at)"
                            + " VALUES (?,?,?,?,clock_timestamp()) ON CONFLICT (request_id,locator) DO NOTHING",
                    UUID.randomUUID(),
                    request,
                    workspace,
                    locator);
        }
        if (!recovery)
            jdbc.query(
                            "SELECT id,workspace_id FROM person_data_reply_deletion WHERE request_id=? AND outcome IS NULL"
                                    + " ORDER BY created_at,id",
                            (rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getLong(2)},
                            request)
                    .forEach(open -> enqueue(request, (UUID) open[0], (Long) open[1]));
        var replies = replies(request).values();
        if (replies.stream().allMatch(reply -> reply.removed() || reply.resolvedAt() != null)) return Gate.READY;
        if (recovery) {
            if (!manifestResolved) return Gate.NEEDS_ADMINISTRATOR;
            jdbc.update(
                    "UPDATE person_data_reply_deletion SET resolved_at=clock_timestamp() WHERE request_id=?"
                            + " AND resolved_at IS NULL AND (outcome IS NULL OR outcome NOT IN ('DELETED','ALREADY_GONE'))",
                    request);
            return Gate.READY;
        }
        return replies.stream().anyMatch(reply -> reply.outcome() == null) ? Gate.WAITING : Gate.NEEDS_ADMINISTRATOR;
    }

    /**
     * Enqueues the delete again when an earlier one is gone, for example after a workspace purge deleted it. The same
     * key returns the action that exists.
     */
    private void enqueue(UUID request, UUID reply, long workspace) {
        actions.enqueue(new ActionRequest(
                ActionKind.SLACK_REPLY_DELETE,
                workspace,
                "slack-reply-delete:" + request,
                KEY_PREFIX + reply,
                mapper.valueToTree(new Payload(reply)),
                null,
                MAX_ATTEMPTS,
                null,
                null));
    }

    /** The request's frozen replies by locator, in the order the erasure froze them. */
    @Transactional(readOnly = true)
    Map<String, Reply> replies(UUID request) {
        var replies = new LinkedHashMap<String, Reply>();
        jdbc.query(
                "SELECT workspace_id,locator,outcome,resolved_at FROM person_data_reply_deletion WHERE request_id=?"
                        + " ORDER BY created_at,id",
                (rs, n) -> {
                    String outcome = rs.getString(3);
                    Timestamp resolved = rs.getTimestamp(4);
                    var reply = new Reply(
                            rs.getLong(1),
                            Objects.requireNonNull(rs.getString(2)),
                            outcome == null ? null : Outcome.valueOf(outcome),
                            resolved == null ? null : resolved.toInstant());
                    replies.put(reply.locator(), reply);
                    return reply;
                },
                request);
        return replies;
    }

    /**
     * Whether a waiting request still has a delete that may run. The runner reads this before it takes the copy fence,
     * so a waiting request costs one query per check.
     */
    @Transactional(readOnly = true)
    boolean stillDeleting(UUID request) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS(SELECT 1 FROM person_data_request q
                  JOIN person_data_reply_deletion r ON r.request_id=q.id AND r.outcome IS NULL
                  JOIN agent_action a ON a.idempotency_key='erasure-reply:'||r.id::text AND a.ended_at IS NULL
                  WHERE q.id=? AND q.state='ERASING' AND q.waiting_for IS NOT NULL)
                """,
                Boolean.class,
                request));
    }

    /** Sets the waiting request's next check. */
    @Transactional
    void postpone(UUID request) {
        jdbc.update(
                "UPDATE person_data_request SET next_check_at=clock_timestamp()+make_interval(secs=>?),"
                        + "version=version+1 WHERE id=? AND state='ERASING'",
                CHECK_AGAIN.toSeconds(),
                request);
    }

    /** Resolves every reply that Hephaestus could not delete and that the administrator was shown. */
    @Transactional(propagation = Propagation.MANDATORY)
    void resolve(UUID request) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET resolved_at=clock_timestamp() WHERE request_id=?"
                        + " AND resolved_at IS NULL AND outcome IS NOT NULL AND outcome NOT IN ('DELETED','ALREADY_GONE')",
                request);
    }

    /** Drops the record with the request's completion; the receipt keeps no locator. */
    @Transactional(propagation = Propagation.MANDATORY)
    void forget(UUID request) {
        jdbc.update("DELETE FROM person_data_reply_deletion WHERE request_id=?", request);
    }

    /**
     * Starts an attempt of the delete: records the first attempt's database time once, and returns the reply. Empty when
     * the request completed or the delete already has an outcome.
     */
    @Transactional
    Optional<Attempt> begin(UUID reply) {
        List<Attempt> started = jdbc.query(
                """
                UPDATE person_data_reply_deletion SET first_attempt_at=COALESCE(first_attempt_at,clock_timestamp())
                WHERE id=? AND outcome IS NULL
                RETURNING workspace_id,locator,first_attempt_at,clock_timestamp()
                """,
                (rs, n) -> new Attempt(
                        rs.getLong(1),
                        Objects.requireNonNull(rs.getString(2)),
                        rs.getTimestamp(3).toInstant().plus(LIMIT),
                        rs.getTimestamp(4).toInstant()),
                reply);
        return started.stream().findFirst();
    }

    /** Records the latest "not now" code of a delete that may still run. */
    @Transactional
    void note(UUID reply, String code) {
        jdbc.update("UPDATE person_data_reply_deletion SET last_code=? WHERE id=? AND outcome IS NULL", code, reply);
    }

    /** Records what the delete came to, once. */
    @Transactional
    void settle(UUID reply, Outcome outcome, @Nullable String code) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET outcome=?,last_code=COALESCE(?,last_code) WHERE id=?"
                        + " AND outcome IS NULL",
                outcome.name(),
                code,
                reply);
    }

    /**
     * Gives an outcome to a delete whose action ended without one, in the transaction that ended it: the reaper, the
     * outbox's own attempt cap, or an exception after the write started.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void ended(UUID reply, Outcome outcome) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET outcome=? WHERE id=? AND outcome IS NULL",
                outcome.name(),
                reply);
    }
}
