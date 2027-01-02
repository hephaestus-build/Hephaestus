package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A plain store that a repair outside an erasure request can erase from (#6188). It is final: a subclass could change
 * what {@link #erase} removes, and the repair would then erase something else than the request does.
 */
public final class StillMatchingJdbcPersonDataStore extends JdbcPersonDataStore implements StillMatchingErasure {
    private final boolean reapplyOnRetry;
    private final @Nullable String filled;

    public StillMatchingJdbcPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction) {
        this(jdbc, mapper, store, table, predicate, columns, keys, redaction, false);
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
            boolean reapplyOnRetry) {
        this(jdbc, mapper, store, table, predicate, columns, keys, redaction, reapplyOnRetry, null);
    }

    /**
     * A store whose redaction keeps rows that still match the person.
     *
     * @param filled the condition on {@code t} of a kept row that holds something of the person again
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
            boolean reapplyOnRetry,
            @Nullable String filled) {
        super(jdbc, mapper, store, table, predicate, columns, keys, redaction);
        if (reapplyOnRetry && redaction.isEmpty())
            throw new IllegalArgumentException("Only a redaction can run again: a delete would change its count");
        this.reapplyOnRetry = reapplyOnRetry;
        this.filled = filled;
    }

    @Override
    public PersonDataSelection left(PersonScope person) {
        return filled == null ? super.left(person) : selectAlso(person, filled);
    }

    @Override
    public boolean reapplyOnRetry() {
        return reapplyOnRetry;
    }

    @Override
    public long eraseStillMatching(PersonDataSelection selection, PersonScope scope) {
        if (selection.unerased().isEmpty()) return eraseSelectedStillMatching(selection, scope);
        // Repeat the redaction on restored rows without counting them again. A new row that now has another
        // author contributes nothing, so only the update of the new rows can give their count.
        var added = Set.copyOf(selection.unerased());
        eraseSelectedStillMatching(
                new PersonDataSelection(selection.rows().stream()
                        .filter(row -> !added.contains(row))
                        .toList()),
                scope);
        return eraseSelectedStillMatching(new PersonDataSelection(selection.unerased()), scope);
    }
}
