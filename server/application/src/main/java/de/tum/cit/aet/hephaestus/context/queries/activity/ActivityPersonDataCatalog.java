package de.tum.cit.aet.hephaestus.context.queries.activity;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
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
class ActivityPersonDataCatalog implements PersonDataCatalog.WorkStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(new WorkspacesStore(
                places,
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "activity_automation",
                        "activity_automation",
                        "t.user_id = ANY(:users)",
                        "workspace_id,user_id",
                        "workspace_id,user_id",
                        "")));
    }
}
