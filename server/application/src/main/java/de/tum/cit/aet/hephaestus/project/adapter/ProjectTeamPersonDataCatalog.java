package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.IdentityAttributes;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's project teams and the team decisions that they recorded (ADR 0165). An erasure deletes the memberships,
 * and the database removes the person's host grants and pairing requests with them. The person's submitted versions
 * stay with their teams, and their notes are gone by then. A decision is the team's record: it keeps its note and
 * loses its author.
 *
 * <p>Export and erasure reach assignments that applied to the account. They also reach pending assignments that match
 * the account's stored identifier for the same login registration. The assignment store runs before the identity
 * store. If a disconnect clears the identifier, a pending assignment no longer matches, even if it appeared in an
 * earlier preview.
 *
 * <p>Each store takes the workspace rows of the person's rows first, so it cannot deadlock with a workspace purge.
 *
 * <p>These stores are live: a row written between the preview and the request goes too. The memberships go after the
 * person's submitted versions, and before the workspace memberships, whose delete would take them first.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"project_team_member", "project_team_assignment", "team_decision"})
public class ProjectTeamPersonDataCatalog implements PersonDataCatalog {

    private static final String ASSIGNMENT_PREDICATE = """
        t.applied_account_id = :account OR (
            t.applied_at IS NULL AND EXISTS (
                SELECT 1 FROM jsonb_to_recordset(CAST(:loginIdentifiers AS jsonb))
                    AS stored("providerRegistrationId" text, identifier text)
                WHERE stored."providerRegistrationId" = t.provider_registration_id AND stored.identifier = t.identifier
            )
        )
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLocks workspaces;
    private final IdentityAttributes identities;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new HeldStore(
                        "project_team_member", "t.account_id=:account", "id,workspace_id,team_id,joined_at", "", -134),
                new AssignmentStore(),
                new HeldStore(
                        "team_decision",
                        "t.decided_by=:account",
                        "id,workspace_id,team_id,version_id,practice_id,problem_identity,state,note,decided_at",
                        "decided_by=NULL",
                        -132));
    }

    /** A live store that takes the workspace rows of the person's rows before the rows. */
    private class HeldStore extends LiveJdbcPersonDataStore {
        private final String workspacesOfThePerson;

        HeldStore(String table, String predicate, String columns, String redaction, int order) {
            super(jdbc, mapper, table, table, predicate, columns, "id,workspace_id", redaction, order);
            workspacesOfThePerson = "SELECT DISTINCT t.workspace_id FROM " + table + " t WHERE " + predicate;
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            holdWorkspaces(JdbcPersonDataStore.parameters(frozenScope, mapper));
            return super.erase(selection, frozenScope);
        }

        void holdWorkspaces(Map<String, Object> bindings) {
            workspaces.holdForErasure(jdbc.query(workspacesOfThePerson, bindings, (rs, row) -> rs.getLong(1)));
        }
    }

    private final class AssignmentStore extends HeldStore {
        AssignmentStore() {
            super(
                    "project_team_assignment",
                    ASSIGNMENT_PREDICATE,
                    "id,workspace_id,team_id,provider_registration_id,identifier,created_at,applied_at",
                    "",
                    -133);
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            return selectUsing(bindings(scope));
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return exportMatchingScope(selection, bindings(frozenScope));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var bindings = bindings(frozenScope);
            holdWorkspaces(bindings);
            // A preview key can outlast the account's link to a pending assignment.
            return jdbc.update(eraseStatement(ASSIGNMENT_PREDICATE), bindings);
        }

        private Map<String, Object> bindings(PersonScope scope) {
            var bindings = new HashMap<>(JdbcPersonDataStore.parameters(scope, mapper));
            var accountId = scope.accountId();
            var stored = accountId == null ? List.of() : identities.storedIdentifiers(accountId);
            bindings.put("loginIdentifiers", mapper.writeValueAsString(stored));
            return bindings;
        }
    }
}
