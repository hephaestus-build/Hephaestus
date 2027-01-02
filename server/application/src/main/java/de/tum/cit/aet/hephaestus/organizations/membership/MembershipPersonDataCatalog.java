package de.tum.cit.aet.hephaestus.organizations.membership;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacesStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
// The membership store selects memberships of team workspaces; the personal space store deletes the space and its
// owner's membership.
@ErasesColumns("membership.account_id")
public class MembershipPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLocks workspaces;
    private final ActorPlaces places;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                new Memberships(),
                new WorkspacesStore(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "workspace_onboarding_settings",
                                "workspace_onboarding_settings",
                                "FALSE",
                                "workspace_id,enabled,revision",
                                "workspace_id",
                                "")));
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
                    "workspace_id,account_id,role,role_source,hidden,review_selected,onboarding_seen_revision,joined_at,left_at,last_left_at,joined_directly",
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
