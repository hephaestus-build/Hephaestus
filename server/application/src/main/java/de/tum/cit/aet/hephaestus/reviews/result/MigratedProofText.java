package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Clears what the sightings and the quotes of migrated results hold of a person's words. Nothing records whose words
 * those are, so an erasure clears all of them. The database refuses it for the sighting of a later result.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "result", propagate = false)
public class MigratedProofText {
    private final NamedParameterJdbcTemplate jdbc;

    /**
     * A sighting keeps its problem, whether the result saw it, its place and its severity. A quote keeps its row, with its
     * source kind, its revision and its digests. The caller holds the lock on the results.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return;
        var rows = new MapSqlParameterSource("workspace", workspaceId).addValue("results", resultIds);
        jdbc.update("""
                UPDATE sighting SET statement = NULL, explanation = NULL, basis = NULL, next_step = NULL
                WHERE workspace_id = :workspace AND result_id IN (:results)
                """, rows);
        jdbc.update("""
                UPDATE evidence SET quote = NULL, source_path = NULL, path = NULL, part_native_id = NULL,
                    part_scope = NULL, part_label = NULL, writer_keys = NULL, writer_account_ids = NULL, call = NULL
                WHERE workspace_id = :workspace AND result_id IN (:results)
                """, rows);
    }
}
