package de.tum.cit.aet.hephaestus.reviews.runs;

import java.util.List;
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
public class TrialLocks {
    private final JdbcTemplate jdbc;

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
