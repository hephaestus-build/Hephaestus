package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
@OwnerScope.StoredOwnerOperation
public class SavedCaseTrials {
    private final JdbcClient jdbc;
    private final ActorPlaces places;

    /** A running test keeps its case alive. A complete page needs one query. */
    @Transactional(readOnly = true)
    public Map<UUID, Instant> lastActivity(long workspace, long requester, List<UUID> cases) {
        if (cases.isEmpty()) return Map.of();
        var result = new HashMap<UUID, Instant>();
        jdbc.sql("""
                SELECT saved_case_id, max(coalesce(completed_at,statement_timestamp()))
                FROM review
                WHERE workspace_id=? AND requested_by_id=? AND saved_case_id=ANY(?)
                GROUP BY saved_case_id
                """)
                .params(workspace, requester, new SqlArrayValue("uuid", cases.toArray()))
                .query(row -> {
                    result.put(row.getObject(1, UUID.class), row.getTimestamp(2).toInstant());
                });
        return result;
    }

    /** Deleting a case sets the link to null. Lock those reviews in the order used by erasure. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForDeletion(long workspace, long requester, UUID savedCase) {
        jdbc.sql("""
                SELECT id FROM review
                WHERE workspace_id=? AND requested_by_id=? AND saved_case_id=?
                ORDER BY id FOR UPDATE
                """).params(workspace, requester, savedCase).query(UUID.class).list();
    }

    /**
     * Lock all linked trials in one order, each through the policy of its own workspace. A new link requires a new
     * transaction, never a late lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(List<UUID> cases) {
        Object[] selected = cases.toArray();
        var workspaces = jdbc.sql("SELECT DISTINCT workspace_id FROM public.evaluation_case_reviews(?) ORDER BY 1")
                .param(new SqlArrayValue("uuid", selected))
                .query((row, _) -> row.getLong(1))
                .list();
        var locked = new HashSet<UUID>();
        places.inOwnWorkspaces(
                workspaces,
                workspace -> locked.addAll(jdbc.sql("""
                        SELECT id FROM review
                        WHERE workspace_id=? AND saved_case_id=ANY(?) AND requested_by_id IS NOT NULL
                        ORDER BY id FOR UPDATE
                        """)
                        .params(workspace, new SqlArrayValue("uuid", selected))
                        .query(UUID.class)
                        .list()));
        var current = jdbc.sql("SELECT review_id FROM public.evaluation_case_reviews(?)")
                .param(new SqlArrayValue("uuid", selected))
                .query(UUID.class)
                .list();
        if (!locked.containsAll(current))
            throw new ConcurrencyFailureException("The trials of the selected cases changed.");
    }
}
