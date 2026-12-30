package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("artifact")
class ArtifactErasure implements PersonDataCatalog.WorkStores, WorkspacePurgeContributor {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ArtifactRecords records;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "artifact",
                        "artifact",
                        """
                EXISTS (SELECT 1 FROM artifact_dependency d
                        WHERE d.workspace_id=t.workspace_id AND d.artifact_id=t.id AND d.account_id=:account)
                """,
                        "workspace_id,id,created_at,expires_at",
                        "workspace_id,id",
                        "") {
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope scope) {
                        return exportMatchingScope(selection, scope);
                    }

                    @Override
                    protected String eraseStatement(String where) {
                        return ArtifactRecords.retireWhere(where);
                    }
                });
    }

    @EventListener
    public void erased(SourceErased event) {
        records.retire(event.workspaceId(), event.dependency());
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        records.purge(workspaceId);
    }
}
