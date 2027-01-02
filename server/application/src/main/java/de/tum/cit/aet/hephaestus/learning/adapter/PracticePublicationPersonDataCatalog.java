package de.tum.cit.aet.hephaestus.learning.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The practice versions that the person created or published. A request spans workspaces and keeps its account binding, so it
 * reaches the publications only through the functions that compare the bound account.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"practice_version", "practice_version_publication", "workflow_decision"})
@ErasesColumns({"practice_version_publication.published_by_account_id", "workflow_decision.admin_id"})
public class PracticePublicationPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                // The guard of an update also reads the publications, which need the workspace.
                ActorStore.inWorkspaces(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "practice_version",
                                "practice_version",
                                "t.created_by_account_id=:account",
                                "id,workspace_id,practice_id,number,name,created_by_account_id,created_at",
                                "id,workspace_id",
                                "created_by_account_id=NULL")),
                ActorStore.inWorkspaces(
                        places,
                        new LiveJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "practice_version_publication",
                                "practice_version_publication",
                                "t.published_by_account_id=:account",
                                "practice_version_id,workspace_id,practice_id,compared_version_id,published_at,channel,test_state,expectation,reason",
                                "practice_version_id,workspace_id",
                                ""),
                        // The application cannot update a publication. The function clears it in every organization.
                        person -> cleared("erase_person_practice_publications", person)),
                ActorStore.inWorkspaces(
                        places,
                        new LiveJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "workflow_decision",
                                "workflow_decision",
                                "t.admin_id=:account",
                                "workspace_id,workflow_key,revision,changed_at",
                                "workspace_id,workflow_key,revision",
                                ""),
                        person -> cleared("erase_person_workflow_decisions", person)));
    }

    private long cleared(String function, PersonScope person) {
        var account = person.accountId();
        if (account == null) return 0;
        return Objects.requireNonNullElse(
                jdbc.queryForObject(
                        "SELECT public." + function + "() WHERE public.current_owner_account()=:account",
                        Map.of("account", account),
                        Long.class),
                0L);
    }
}
