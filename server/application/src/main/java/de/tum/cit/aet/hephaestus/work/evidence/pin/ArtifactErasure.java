package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores(
        value = "artifact",
        dependents = @PersonDataStores.Dependent(table = "artifact_dependency", store = "artifact"))
@ErasesColumns("artifact_dependency.account_id")
class ArtifactErasure implements PersonDataCatalog.WorkStores, WorkspacePurgeContributor, WorkspaceBoundPurge {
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
                t.workspace_id=public.current_owner_workspace() AND EXISTS (SELECT 1 FROM artifact_dependency d
                        WHERE d.workspace_id=t.workspace_id AND d.artifact_id=t.id AND d.account_id=:account)
                """,
                        "workspace_id,id,created_at,expires_at",
                        "workspace_id,id",
                        "") {
                    private boolean authorized(PersonScope scope) {
                        if (scope.accountId() == null) return false;
                        if (!scope.accountId()
                                .equals(jdbc.getJdbcOperations()
                                        .queryForObject("SELECT public.current_owner_account()", Long.class)))
                            throw new SecurityException();
                        return true;
                    }

                    @Override
                    public PersonDataSelection select(PersonScope scope) {
                        var rows = new ArrayList<PersonDataSelection.RowKey>();
                        if (authorized(scope)) {
                            for (long workspace : records.workspaces())
                                rows.addAll(records.inWorkspace(
                                        workspace, () -> super.select(scope).rows()));
                        }
                        return new PersonDataSelection(rows);
                    }

                    private List<Long> workspaces(PersonDataSelection selection) {
                        return selection.rows().stream()
                                .map(row -> Long.parseLong(
                                        Objects.requireNonNull(row.columns().get("workspace_id"))))
                                .distinct()
                                .sorted()
                                .toList();
                    }

                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope scope) {
                        var result = new ArrayList<JsonNode>();
                        if (authorized(scope)) {
                            for (long workspace : workspaces(selection))
                                result.addAll(
                                        records.inWorkspace(workspace, () -> exportMatchingScope(selection, scope)));
                        }
                        return result;
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        if (!authorized(scope)) return 0;
                        long account = Objects.requireNonNull(scope.accountId());
                        long erased = 0;
                        for (long workspace : workspaces(selection)) {
                            var frozen = selection.rows().stream()
                                    .filter(row -> Long.toString(workspace)
                                            .equals(row.columns().get("workspace_id")))
                                    .map(row -> UUID.fromString(
                                            Objects.requireNonNull(row.columns().get("id"))))
                                    .toList();
                            erased += records.inWorkspace(
                                    workspace, () -> records.retirePerson(workspace, account, frozen));
                        }
                        return erased;
                    }

                    @Override
                    public boolean reapplyOnRetry() {
                        return true;
                    }
                });
    }

    @EventListener
    public void erased(SourceErased event) {
        // A board sender removes a submission from an account transaction. Require both the source and the person.
        Long account = jdbc.getJdbcOperations().queryForObject("SELECT public.current_owner_account()", Long.class);
        if (account == null) records.retire(event.workspaceId(), event.dependency(), null);
        else
            records.inWorkspace(
                    event.workspaceId(), () -> records.retire(event.workspaceId(), event.dependency(), account));
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        Long account = jdbc.getJdbcOperations().queryForObject("SELECT public.current_owner_account()", Long.class);
        if (account != null) {
            if (!Boolean.TRUE.equals(jdbc.getJdbcOperations()
                    .queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM workspace WHERE id=? AND personal_account_id=?)",
                            Boolean.class,
                            workspaceId,
                            account))) throw new SecurityException();
            records.inWorkspace(workspaceId, () -> {
                records.purge(workspaceId);
                return true;
            });
        }
    }

    @Override
    public void deleteBoundRows(long workspaceId) {
        records.purge(workspaceId);
    }
}
