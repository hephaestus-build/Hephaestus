package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog.Store;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionPersonStores implements IntegrationRows.Stores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public Store connectionRows(
            String step, String table, String column, boolean link, String fields, String keys, String redact) {
        var target = link ? "identity_id" : "subject";
        var predicate = """
                COALESCE(public.current_owner_account(),-1)=:account AND
                (t.workspace_id,t.connection_id,t."%s") IN (
                    SELECT s.workspace_id,s.connection_id,s.%s
                    FROM jsonb_to_recordset(CAST(:identities AS jsonb)) i("serverId" bigint,subject text,"teamId" text)
                    JOIN public.integration_server_view p ON p.id=i."serverId"
                    CROSS JOIN LATERAL public.tool_person_subjects(p.type%s) s
                    WHERE (s.server_id,s.subject)=(i."serverId",i.subject) AND (i."teamId" IS NULL OR s.team_id=i."teamId"))
                """.formatted(column, target, link ? ",t.identity_id" : "");

        return new SelectedRows(jdbc, mapper, step, table, predicate, fields, keys, redact);
    }

    private static final class SelectedRows extends JdbcPersonDataStore {
        private final Set<String> keyColumns;

        SelectedRows(
                NamedParameterJdbcTemplate jdbc,
                ObjectMapper mapper,
                String store,
                String table,
                String predicate,
                String fields,
                String keys,
                String redact) {
            super(jdbc, mapper, store, table, predicate, fields, keys, redact);
            keyColumns = Set.of(keys.split(","));
        }

        @Override
        public void prepareErasure(PersonDataSelection selection, PersonScope scope) {
            if (!Set.copyOf(selection.rows()).containsAll(select(scope).rows()))
                throw new PersonDataSelectionIncomplete("Selection lacks rows of " + store());
        }

        private void check(PersonDataSelection selection) {
            for (var key : selection.rows())
                if (!key.columns().keySet().equals(keyColumns))
                    throw new IllegalArgumentException("Unexpected row key for " + store());
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope scope) {
            check(selection);
            return exportMatchingScope(selection, scope);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope scope) {
            check(selection);
            return eraseSelectedStillMatching(selection, scope);
        }
    }
}
