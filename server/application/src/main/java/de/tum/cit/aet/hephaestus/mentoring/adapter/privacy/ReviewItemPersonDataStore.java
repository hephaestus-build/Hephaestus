package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.ObjectMapper;

final class ReviewItemPersonDataStore extends CopyingPersonDataStore {
    private final NamedParameterJdbcTemplate jdbc;

    ReviewItemPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction) {
        super(jdbc, mapper, bindings, store, table, predicate, columns, keys, redaction);
        this.jdbc = jdbc;
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return 0;
        lockReviews(selection);
        return super.erase(selection, frozenScope);
    }

    /**
     * Locks the review of each row that this step deletes, in ID order and before the first delete. Such a row has no
     * result when its review did not finish it.
     */
    private void lockReviews(PersonDataSelection selection) {
        var reviews = selection.rows().stream()
                .map(row -> UUID.fromString(Objects.requireNonNull(row.columns().get("review_id"))))
                .distinct()
                .toArray();
        jdbc.query(
                "SELECT r.id FROM review r WHERE r.id=ANY(:reviews) ORDER BY r.id FOR UPDATE",
                Map.of("reviews", new SqlArrayValue("uuid", reviews)),
                row -> {});
    }
}
