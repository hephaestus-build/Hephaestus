package de.tum.cit.aet.hephaestus.reviews.runs;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class SavedCaseTrials {
    private final JdbcTemplate jdbc;

    /** A running test keeps its case alive. A complete page needs one query. */
    @Transactional(readOnly = true)
    public Map<UUID, Instant> lastActivity(long workspace, long requester, List<UUID> cases) {
        if (cases.isEmpty()) return Map.of();
        var result = new HashMap<UUID, Instant>();
        jdbc.query(
                """
                SELECT saved_case_id, max(coalesce(completed_at,statement_timestamp()))
                FROM review
                WHERE workspace_id=? AND requested_by_id=? AND saved_case_id=ANY(?)
                GROUP BY saved_case_id
                """,
                row -> {
                    result.put(row.getObject(1, UUID.class), row.getTimestamp(2).toInstant());
                },
                workspace,
                requester,
                new SqlArrayValue("uuid", cases.toArray()));
        return result;
    }

    /** Deleting a case sets the link to null. Lock those reviews in the order used by erasure. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForDeletion(long workspace, long requester, UUID savedCase) {
        jdbc.queryForList("""
                SELECT id FROM review
                WHERE workspace_id=? AND requested_by_id=? AND saved_case_id=?
                ORDER BY id FOR UPDATE
                """, UUID.class, workspace, requester, savedCase);
    }

    /** Lock all linked trials in one order. A new link requires a new transaction, never a late lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(List<UUID> cases) {
        Object[] selected = cases.toArray();
        var locked = jdbc.queryForList("""
                SELECT r.id FROM review r
                JOIN public.evaluation_case_reviews(?) c ON r.workspace_id=c.workspace_id AND r.id=c.review_id
                ORDER BY r.id FOR UPDATE OF r
                """, UUID.class, new SqlArrayValue("uuid", selected));
        var current = jdbc.queryForList(
                "SELECT review_id FROM public.evaluation_case_reviews(?)",
                UUID.class,
                new SqlArrayValue("uuid", selected));
        if (!Set.copyOf(locked).containsAll(current))
            throw new ConcurrencyFailureException("The trials of the selected cases changed.");
    }
}
