package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReferenceErasure;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.ObjectMapper;

final class ScanReportReferencePersonDataStore extends CopyingPersonDataStore {
    private final ScanReferenceErasure reports;
    private final NamedParameterJdbcTemplate jdbc;

    ScanReportReferencePersonDataStore(
            ScanReferenceErasure reports,
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction,
            int order) {
        super(jdbc, mapper, bindings, store, table, predicate, columns, keys, redaction, order);
        this.reports = reports;
        this.jdbc = jdbc;
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        var rows = querySelected(
                "jsonb_build_object('workspaceId',t.workspace_id,'resultId',t.result_id)::text",
                "review_item t",
                selection);
        var withResult =
                rows.stream().filter(row -> !row.path("resultId").isNull()).toList();
        lockReviews(
                selection,
                withResult.stream()
                        .map(row -> UUID.fromString(row.path("resultId").asString()))
                        .toArray());
        var byWorkspace = withResult.stream()
                .collect(Collectors.groupingBy(row -> row.path("workspaceId").longValue()));
        long erased = 0;
        for (var entry : byWorkspace.entrySet())
            erased += reports.eraseResultReferences(
                    entry.getKey(),
                    entry.getValue().stream()
                            .map(row -> UUID.fromString(row.path("resultId").asString()))
                            .distinct()
                            .toList());
        return erased + super.erase(selection, frozenScope);
    }

    /**
     * Locks the review of each row that this step deletes, in ID order and before the first delete. Such a row has no
     * result when its review did not finish it, and another review can reuse a selected result.
     */
    private void lockReviews(PersonDataSelection selection, Object[] results) {
        var reviews = selection.rows().stream()
                .map(row -> UUID.fromString(Objects.requireNonNull(row.columns().get("review_id"))))
                .distinct()
                .toArray();
        jdbc.query(
                "SELECT r.id FROM review r WHERE r.id=ANY(:reviews) OR r.id IN(SELECT i.review_id FROM review_item i"
                        + " WHERE i.result_id=ANY(:results)) ORDER BY r.id FOR UPDATE",
                Map.of(
                        "reviews", new SqlArrayValue("uuid", reviews),
                        "results", new SqlArrayValue("uuid", results)),
                row -> {});
    }
}
