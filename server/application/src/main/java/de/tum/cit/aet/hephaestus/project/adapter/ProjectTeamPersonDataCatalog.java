package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's project teams and the team decisions that they recorded (ADR 0165). An erasure deletes the memberships,
 * and the database removes the person's host grants and pairing requests with them. The person's submitted versions
 * stay with their teams, and their notes are gone by then. A decision is the team's record: it keeps its note and
 * loses its author.
 *
 * <p>For rows that link a provider identifier to a team, export and erasure use the account in each applied row.
 * Before any code writes these rows, export and erasure must also reach pending rows through the account's stored
 * identifier and login provider.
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

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLocks workspaces;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new HeldStore(
                        "project_team_member", "t.account_id=:account", "id,workspace_id,team_id,joined_at", "", -134),
                new HeldStore(
                        "project_team_assignment",
                        // After LF-IDENTITY lands, also match the account's stored identifier under the same provider.
                        "t.applied_account_id=:account",
                        "id,workspace_id,team_id,provider_registration_id,identifier,created_at,applied_at",
                        "",
                        -133),
                new HeldStore(
                        "team_decision",
                        "t.decided_by=:account",
                        "id,workspace_id,team_id,version_id,practice_id,problem_identity,state,note,decided_at",
                        "decided_by=NULL",
                        -132));
    }

    /** A live store that takes the workspace rows of the person's rows before the rows. */
    private final class HeldStore extends LiveJdbcPersonDataStore {
        private final String workspacesOfThePerson;

        HeldStore(String table, String predicate, String columns, String redaction, int order) {
            super(jdbc, mapper, table, table, predicate, columns, "id,workspace_id", redaction, order);
            workspacesOfThePerson = "SELECT DISTINCT t.workspace_id FROM " + table + " t WHERE " + predicate;
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            workspaces.holdForErasure(jdbc.query(
                    workspacesOfThePerson,
                    JdbcPersonDataStore.parameters(frozenScope, mapper),
                    (rs, row) -> rs.getLong(1)));
            return super.erase(selection, frozenScope);
        }
    }
}
