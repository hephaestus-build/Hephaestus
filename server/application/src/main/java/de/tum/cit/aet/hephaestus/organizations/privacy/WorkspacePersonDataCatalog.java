package de.tum.cit.aet.hephaestus.organizations.privacy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"membership", "workspace_onboarding_settings", "workspace", "emergency_access"})
// The membership store selects memberships of team workspaces; the personal space store deletes the space and its
// owner's membership.
@ErasesColumns({"membership.account_id", "workspace.personal_account_id"})
public class WorkspacePersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLifecycleService personalSpaces;
    private final WorkspaceLocks workspaces;
    private final ActorPlaces places;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Memberships(),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "workspace_onboarding_settings",
                        "workspace_onboarding_settings",
                        "FALSE",
                        "workspace_id,enabled,required_connection_ids,revision",
                        "workspace_id",
                        ""),
                new PersonalSpacePersonDataStore(jdbc, mapper, personalSpaces),
                ActorStore.inWorkspaces(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "emergency_access",
                                "emergency_access",
                                "t.instance_admin_id=:account",
                                "id,workspace_id,reason,started_at,expires_at,ended_at",
                                "id,workspace_id",
                                // An access that is open ends here, so none stays open without its admin.
                                "ended_at=CASE WHEN ended_at IS NULL AND expires_at > statement_timestamp()"
                                        + " THEN greatest(started_at, statement_timestamp()) ELSE ended_at END,"
                                        + "instance_admin_id=NULL,reason=NULL")));
    }

    /**
     * The person's memberships of team workspaces. The workspace rows go first.
     */
    private final class Memberships extends JdbcPersonDataStore implements HoldsWorkspaceRows {
        // A personal space is the owner's alone: PersonalSpacePersonDataStore exports it and disposes of it whole.
        private static final String OF_THE_PERSON = "t.account_id=:account AND NOT EXISTS (SELECT 1 FROM workspace w"
                + " WHERE w.id=t.workspace_id AND w.kind='PERSONAL')";

        Memberships() {
            super(
                    jdbc,
                    mapper,
                    "membership",
                    "membership",
                    OF_THE_PERSON,
                    "workspace_id,account_id,role,role_source,hidden,review_selected,onboarding_seen_revision,joined_at,left_at,last_left_at,listed_by_connection_ids,joined_directly",
                    "workspace_id,account_id",
                    "");
        }

        @Override
        public void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope) {
            workspaces.holdForErasure(jdbc.query(
                    "SELECT t.workspace_id FROM membership t WHERE " + OF_THE_PERSON,
                    parameters(frozenScope, mapper),
                    (rs, row) -> rs.getLong(1)));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            holdWorkspaceRows(selection, frozenScope);
            return super.erase(selection, frozenScope);
        }
    }
}
