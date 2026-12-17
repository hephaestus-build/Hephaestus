package de.tum.cit.aet.hephaestus.core.privacy.spi;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A plain store that a repair outside an erasure request can erase from (#6188). It is final: a subclass could change
 * what {@link #erase} removes, and the repair would then erase something else than the request does.
 */
public final class StillMatchingJdbcPersonDataStore extends JdbcPersonDataStore implements StillMatchingErasure {
    public StillMatchingJdbcPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction,
            int order) {
        super(jdbc, mapper, store, table, predicate, columns, keys, redaction, order);
    }

    @Override
    public long eraseStillMatching(PersonDataSelection selection, PersonScope scope) {
        return eraseSelectedStillMatching(selection, scope);
    }
}
