package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's agreed check-ins. Each check-in names its goal by id. The person-data job binds the account and
 * erases its check-ins, including those created after the preview.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("mentor_check_in")
public class MentorCheckInPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "mentor_check_in",
                "mentor_check_in",
                "t.account_id = :account",
                "id,request_id,goal_id,weekday,local_time,time_zone,state,revision,created_at,updated_at",
                "id",
                "",
                386));
    }
}
