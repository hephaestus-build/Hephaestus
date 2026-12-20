package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A plain store that a repair outside an erasure request can erase from (#6188). It is final: a subclass could change
 * what {@link #erase} removes, and the repair would then erase something else than the request does.
 */
public final class StillMatchingJdbcPersonDataStore extends JdbcPersonDataStore implements StillMatchingErasure {
    private final boolean reapplyOnRetry;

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
        this(jdbc, mapper, store, table, predicate, columns, keys, redaction, order, false);
    }

    /**
     * A store whose redaction runs again on a later pass of a request, also after its receipt, when
     * {@code reapplyOnRetry} is set ({@link #reapplyOnRetry()}).
     */
    public StillMatchingJdbcPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction,
            int order,
            boolean reapplyOnRetry) {
        super(jdbc, mapper, store, table, predicate, columns, keys, redaction, order);
        if (reapplyOnRetry && redaction.isEmpty())
            throw new IllegalArgumentException("Only a redaction can run again: a delete would change its count");
        this.reapplyOnRetry = reapplyOnRetry;
    }

    @Override
    public boolean reapplyOnRetry() {
        return reapplyOnRetry;
    }

    @Override
    public long eraseStillMatching(PersonDataSelection selection, PersonScope scope) {
        return eraseSelectedStillMatching(selection, scope);
    }
}
