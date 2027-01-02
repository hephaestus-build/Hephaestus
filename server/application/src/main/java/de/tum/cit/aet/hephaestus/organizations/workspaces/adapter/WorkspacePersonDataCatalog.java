package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"workspace", "emergency_access"})
@ErasesColumns("workspace.personal_account_id")
public class WorkspacePersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLifecycleService personalSpaces;
    private final ActorPlaces places;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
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
}
