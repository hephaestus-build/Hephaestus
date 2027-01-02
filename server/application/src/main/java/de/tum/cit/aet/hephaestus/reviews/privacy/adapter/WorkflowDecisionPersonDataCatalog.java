package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ReviewStores;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The Workflow settings that the person decided. A request spans workspaces and keeps its account binding, so it clears
 * a decision only through the function that compares the bound account.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns("workflow_decision.admin_id")
public class WorkflowDecisionPersonDataCatalog implements ReviewStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(ActorStore.inWorkspaces(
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
                this::clearDecisions));
    }

    /** The application cannot update a decision. The function clears it in every organization. */
    private long clearDecisions(PersonScope person) {
        var account = person.accountId();
        if (account == null) return 0;
        return Objects.requireNonNullElse(
                jdbc.queryForObject(
                        "SELECT public.erase_person_workflow_decisions() WHERE public.current_owner_account()=:account",
                        Map.of("account", account),
                        Long.class),
                0L);
    }
}
