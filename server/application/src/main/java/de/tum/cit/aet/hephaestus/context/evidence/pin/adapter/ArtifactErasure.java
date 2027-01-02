package de.tum.cit.aet.hephaestus.context.evidence.pin.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores(
        value = "artifact",
        dependents = {
            @PersonDataStores.Dependent(table = "artifact_dependency", store = "artifact"),
            @PersonDataStores.Dependent(table = "artifact_reference", store = "artifact")
        })
@ErasesColumns("artifact_dependency.account_id")
public class ArtifactErasure implements PersonDataCatalog.WorkStores, WorkspacePurgeContributor, WorkspaceBoundPurge {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ArtifactRecords records;
    private final Workspaces spaces;
    private final OwnerScope owners;
    private final EntityManager entities;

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
                        WHERE d.workspace_id=t.workspace_id AND d.artifact_id=t.id
                          AND (d.account_id=:account OR d.source_key=ANY(:writers)))
                """,
                        "workspace_id,id,created_at,expires_at",
                        "workspace_id,id",
                        "") {
                    private boolean authorized(PersonScope scope) {
                        Long owner = jdbc.getJdbcOperations()
                                .queryForObject("SELECT public.current_owner_account()", Long.class);
                        if (!Objects.equals(scope.accountId(), owner)) throw new SecurityException();
                        return owner != null || !scope.identities().isEmpty();
                    }

                    private Map<String, Object> bindings(PersonScope scope) {
                        var bindings = new HashMap<>(parameters(scope, mapper));
                        bindings.put(
                                "writers",
                                new SqlArrayValue("text", writers(scope).toArray()));
                        return bindings;
                    }

                    @Override
                    public PersonDataSelection select(PersonScope scope) {
                        var rows = new ArrayList<PersonDataSelection.RowKey>();
                        if (authorized(scope)) {
                            for (long workspace : spaces.allIds())
                                rows.addAll(records.inWorkspace(
                                        workspace,
                                        () -> selectUsing(bindings(scope)).rows()));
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
                                result.addAll(records.inWorkspace(
                                        workspace, () -> exportMatchingScope(selection, bindings(scope))));
                        }
                        return result;
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope scope) {
                        if (!authorized(scope)) return 0;
                        long erased = 0;
                        for (long workspace : workspaces(selection)) {
                            var frozen = selection.rows().stream()
                                    .filter(row -> Long.toString(workspace)
                                            .equals(row.columns().get("workspace_id")))
                                    .map(row -> UUID.fromString(
                                            Objects.requireNonNull(row.columns().get("id"))))
                                    .toList();
                            erased += records.inWorkspace(
                                    workspace,
                                    () -> records.retirePerson(workspace, scope.accountId(), writers(scope), frozen));
                        }
                        return erased;
                    }

                    @Override
                    public boolean reapplyOnRetry() {
                        return true;
                    }
                });
    }

    private static List<String> writers(PersonScope scope) {
        return scope.identities().stream().map(SourceDependencies::writer).toList();
    }

    @EventListener
    public void erased(SourceErased event) {
        // A board sender removes a submission from an account transaction. Require both the source and the person.
        Long account = jdbc.getJdbcOperations().queryForObject("SELECT public.current_owner_account()", Long.class);
        if (account == null) {
            entities.flush();
            owners.inWorkspaceJob(event.workspaceId(), () -> {
                records.retire(event.workspaceId(), event.dependency(), null);
                entities.flush();
            });
        } else
            records.inWorkspace(
                    event.workspaceId(), () -> records.retire(event.workspaceId(), event.dependency(), account));
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        Long account = jdbc.getJdbcOperations().queryForObject("SELECT public.current_owner_account()", Long.class);
        if (account != null) {
            if (spaces.personalId(account).filter(workspaceId::equals).isEmpty()) throw new SecurityException();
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
