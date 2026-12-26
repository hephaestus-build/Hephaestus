package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The four keys are the entire export. Recheck the frozen identities across workspaces before exporting. */
@RequiredArgsConstructor
final class RepositoryReadersPersonDataStore implements PersonDataCatalog.Store {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public String store() {
        return "resource_reader";
    }

    @Override
    public int getOrder() {
        return 100;
    }

    @Override
    public boolean selectionMustStayUnchanged() {
        return false;
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return new PersonDataSelection(jdbc.query(
                "SELECT * FROM public.repository_reader_keys(CAST(:identities AS jsonb)) ORDER BY 1,2,3,4",
                JdbcPersonDataStore.parameters(scope, mapper),
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "workspace_id", Long.toString(rs.getLong(1)),
                        "repository_to_monitor_id", Long.toString(rs.getLong(2)),
                        "provider_id", Long.toString(rs.getLong(3)),
                        "reader_native_id", Long.toString(rs.getLong(4))))));
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        if (selection.rows().isEmpty()) return List.of();
        return jdbc.query(
                """
                SELECT to_jsonb(r)::text FROM public.repository_reader_keys(CAST(:identities AS jsonb)) r
                JOIN jsonb_to_recordset(CAST(:keys AS jsonb)) k(workspace_id bigint, repository_to_monitor_id bigint,
                    provider_id bigint, reader_native_id bigint)
                USING (workspace_id, repository_to_monitor_id, provider_id, reader_native_id)
                ORDER BY r.workspace_id, r.repository_to_monitor_id, r.provider_id, r.reader_native_id
                """,
                Map.of(
                        "identities",
                        mapper.writeValueAsString(frozenScope.identities()),
                        "keys",
                        mapper.writeValueAsString(selection.rows().stream()
                                .map(PersonDataSelection.RowKey::columns)
                                .toList())),
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        // A listing can arrive after selection. Remove all current matches, even for an older request without keys.
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT public.erase_repository_readers(CAST(:identities AS jsonb))",
                JdbcPersonDataStore.parameters(frozenScope, mapper),
                Long.class));
    }
}
