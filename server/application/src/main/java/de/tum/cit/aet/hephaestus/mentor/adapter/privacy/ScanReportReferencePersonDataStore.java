package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReferenceErasure;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

final class ScanReportReferencePersonDataStore extends CopyingPersonDataStore {
    private final ScanReferenceErasure reports;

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
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        var rows = querySelected(
                "jsonb_build_object('workspaceId',t.workspace_id,'resultId',t.result_id)::text",
                "review_item t",
                selection);
        var byWorkspace = rows.stream()
                .filter(row -> !row.path("resultId").isNull())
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
}
