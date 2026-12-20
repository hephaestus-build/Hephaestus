package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataReplyDeletions.Gate;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The copies outside Hephaestus that a store removes before its erasure step (#5447 C, B40), kept on the request as
 * {@link PersonDataReplyDeletions} keeps its reply deletes: the erasure records each copy, waits while one may still be
 * removed, and lists each one whose removal ended without removing it until an administrator resolves it.
 *
 * <p>A removal ends on its own outcome, or the erasure ends it: at {@link PersonDataReplyDeletions#LIMIT} after its
 * enqueue ({@code WAIT_BOUND}), or at once when its store no longer names it because a disconnect or a workspace purge
 * deleted its rows ({@code ROW_GONE}). Only a {@code WAIT_BOUND} record may change afterwards, once, to the removal's own
 * outcome: the removal keeps running past the bound.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataExternalRemovals {
    static final String WAIT_BOUND = "WAIT_BOUND";
    static final String ROW_GONE = "ROW_GONE";
    /** How long a waiting request rests while no removal action is live, for example after a lost delete response. */
    static final Duration CHECK_IDLE = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;

    /**
     * Records the store's removals and says what its erasure step does. Runs under the request lock in the step's
     * transaction: the request row, then this record. No outbox runs during a recovery run, so recovery waits only while
     * an open removal still has a live action, which runs after start. Without one, the administrator decides.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Gate gate(
            UUID request,
            String store,
            List<ExternalRemoval> removals,
            PersonDataReplyDeletions.@Nullable Evidence recovery) {
        recordRows(request, store, removals);
        settleRows(request, removals);
        // The store's rows are gone, so its removal can never run: the copy may still be there.
        var named = removals.stream().map(ExternalRemoval::removalId).toArray(UUID[]::new);
        jdbc.update(
                "UPDATE person_data_external_removal SET outcome='NOT_CONFIRMED_GONE',last_code=? WHERE request_id=?"
                        + " AND store=? AND outcome IS NULL AND NOT (removal_id = ANY (?))",
                ROW_GONE,
                request,
                store,
                named);
        jdbc.update(
                "UPDATE person_data_external_removal SET outcome='NOT_CONFIRMED_GONE',last_code=? WHERE request_id=?"
                        + " AND store=? AND outcome IS NULL AND enqueued_at+make_interval(secs=>?)<=clock_timestamp()",
                WAIT_BOUND,
                request,
                store,
                PersonDataReplyDeletions.LIMIT.toSeconds());
        if (recovery != null) {
            // Only a fact that names the copy resolves it: the administrator's replayed resolution covered the copies
            // that the page showed then, which a copy recorded only now was not among.
            jdbc
                    .query(
                            "SELECT id,workspace_id,removal_id FROM person_data_external_removal WHERE request_id=?"
                                    + " AND store=? AND resolved_at IS NULL",
                            (rs, n) -> new Object[] {
                                rs.getObject(1, UUID.class), digest(rs.getLong(2), rs.getObject(3, UUID.class))
                            },
                            request,
                            store)
                    .stream()
                    .filter(row -> recovery.settledReplies().contains((String) row[1]))
                    .forEach(row -> jdbc.update(
                            "UPDATE person_data_external_removal SET resolved_at=clock_timestamp() WHERE id=?",
                            row[0]));
        }
        var outcomes = jdbc.query(
                "SELECT outcome,resolved_at IS NOT NULL FROM person_data_external_removal WHERE request_id=? AND store=?",
                (rs, n) -> new Recorded(rs.getString(1), rs.getBoolean(2)),
                request,
                store);
        if (outcomes.stream().allMatch(Recorded::done)) return Gate.READY;
        boolean open = outcomes.stream().anyMatch(each -> each.outcome() == null);
        if (recovery != null) return open && live(request, store) ? Gate.WAITING : Gate.NEEDS_ADMINISTRATOR;
        return open ? Gate.WAITING : Gate.NEEDS_ADMINISTRATOR;
    }

    /**
     * Records the store's removals on the request as soon as its preparation wrote them, so a disconnect or purge before
     * the store's step still finds each one. Idempotent; it decides nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID request, String store, List<ExternalRemoval> removals) {
        recordRows(request, store, removals);
    }

    private void recordRows(UUID request, String store, List<ExternalRemoval> removals) {
        for (var removal : removals) {
            jdbc.update(
                    """
                    INSERT INTO person_data_external_removal(id,request_id,store,removal_id,workspace_id,locator,action_id,
                        enqueued_at,created_at)
                    VALUES (?,?,?,?,?,?,?,?,clock_timestamp())
                    ON CONFLICT (request_id,removal_id) DO UPDATE SET locator=EXCLUDED.locator,action_id=EXCLUDED.action_id
                    WHERE person_data_external_removal.outcome IS NULL
                    """,
                    UUID.randomUUID(),
                    request,
                    store,
                    removal.removalId(),
                    removal.workspaceId(),
                    removal.locator(),
                    removal.actionId(),
                    Timestamp.from(removal.enqueuedAt()));
        }
    }

    /**
     * Writes each terminal removal's outcome: the first one of an open record, and the late one of a record that the
     * wait bound ended. Any other record keeps its outcome. Runs where the request is locked.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(UUID request, List<ExternalRemoval> removals) {
        settleRows(request, removals);
    }

    private void settleRows(UUID request, List<ExternalRemoval> removals) {
        for (var removal : removals) {
            if (removal.state() == ExternalRemoval.State.PENDING) continue;
            jdbc.update(
                    "UPDATE person_data_external_removal SET outcome=?,last_code=NULL WHERE request_id=? AND removal_id=?"
                            + " AND resolved_at IS NULL AND (outcome IS NULL OR last_code=?)",
                    removal.state().name(),
                    request,
                    removal.removalId(),
                    WAIT_BOUND);
        }
    }

    /** Whether a removal of the store may still run now, so its wait checks again soon. */
    @Transactional(readOnly = true)
    public boolean removing(UUID request, String store) {
        return live(request, store);
    }

    private boolean live(UUID request, String store) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM person_data_external_removal r
                  JOIN agent_action a ON a.id=r.action_id AND a.ended_at IS NULL
                  WHERE r.request_id=? AND r.store=? AND r.outcome IS NULL)
                """, Boolean.class, request, store));
    }

    /**
     * Whether a request that waits at its removal gate may rest without a pass: every open removal still has a live action
     * within the wait bound. The runner reads this before it takes the copy fence, so a waiting request costs one query
     * per check, as for its reply deletes. One removal that needs the gate, because it is past the bound, its action
     * ended or its rows went, runs the pass for all of them, so a live removal never hides another one.
     */
    @Transactional(readOnly = true)
    public boolean stillRemoving(UUID request) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM person_data_request q
                  WHERE q.id=? AND q.state='ERASING' AND q.waiting_for='MENTOR_RETRACT'
                    AND EXISTS(SELECT 1 FROM person_data_external_removal r WHERE r.request_id=q.id AND r.outcome IS NULL)
                    AND NOT EXISTS(SELECT 1 FROM person_data_external_removal r
                      WHERE r.request_id=q.id AND r.outcome IS NULL
                        AND (r.enqueued_at+make_interval(secs=>?)<=clock_timestamp()
                          OR NOT EXISTS(SELECT 1 FROM agent_action a WHERE a.id=r.action_id AND a.ended_at IS NULL))))
                """, Boolean.class, request, PersonDataReplyDeletions.LIMIT.toSeconds()));
    }

    /**
     * Every recorded copy, with who acts on it. {@code live} is the store's current view: a record that the wait bound
     * ended shows as gone once its removal removed it, without a write, for a read-only listing.
     */
    @Transactional(readOnly = true)
    public List<ListedCopy> listed(UUID request, Map<UUID, ExternalRemoval> live) {
        var copies = new ArrayList<ListedCopy>();
        jdbc.query(
                "SELECT removal_id,workspace_id,locator,outcome,last_code,resolved_at IS NOT NULL"
                        + " FROM person_data_external_removal WHERE request_id=? ORDER BY created_at,id",
                rs -> {
                    UUID removal = Objects.requireNonNull(rs.getObject(1, UUID.class));
                    String outcome = rs.getString(4);
                    boolean resolved = rs.getBoolean(6);
                    var now = live.get(removal);
                    boolean lateGone = WAIT_BOUND.equals(rs.getString(5))
                            && now != null
                            && now.state().removed();
                    CopyHandler handler = outcome == null || removed(outcome) || lateGone
                            ? CopyHandler.HEPHAESTUS
                            : resolved ? CopyHandler.ADMINISTRATOR : CopyHandler.DELETE_FAILED;
                    copies.add(new ListedCopy(rs.getLong(2), Objects.requireNonNull(rs.getString(3)), handler));
                },
                request);
        return copies;
    }

    /** Resolves every copy that Hephaestus could not remove and that the administrator was shown. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(UUID request) {
        resolveRows(request);
    }

    private void resolveRows(UUID request) {
        jdbc.update(
                "UPDATE person_data_external_removal SET resolved_at=clock_timestamp() WHERE request_id=?"
                        + " AND resolved_at IS NULL AND outcome IS NOT NULL AND outcome NOT IN ('DELETED','ALREADY_GONE')",
                request);
    }

    /** The store's removed or resolved copies, each as its digest, for the fact that a later recovery replays. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> settledDigests(UUID request, String store) {
        return jdbc
                .query(
                        "SELECT workspace_id,removal_id FROM person_data_external_removal WHERE request_id=? AND store=?"
                                + " AND (resolved_at IS NOT NULL OR outcome IN ('DELETED','ALREADY_GONE'))"
                                + " ORDER BY workspace_id,removal_id",
                        (rs, n) -> digest(rs.getLong(1), rs.getObject(2, UUID.class)),
                        request,
                        store)
                .stream()
                .distinct()
                .toList();
    }

    /** A removed copy in a settled fact: its stable id, never its locator, which can change while it is in flight. */
    static String digest(long workspaceId, UUID removal) {
        return PersonDataReplyDeletions.digest(workspaceId, "mentor-effect:" + removal);
    }

    /** Drops the record with the request's completion; the receipt keeps no locator. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(UUID request) {
        jdbc.update("DELETE FROM person_data_external_removal WHERE request_id=?", request);
    }

    private static boolean removed(String outcome) {
        return outcome.equals("DELETED") || outcome.equals("ALREADY_GONE");
    }

    private record Recorded(@Nullable String outcome, boolean resolved) {
        boolean done() {
            return resolved || (outcome != null && removed(outcome));
        }
    }
}
