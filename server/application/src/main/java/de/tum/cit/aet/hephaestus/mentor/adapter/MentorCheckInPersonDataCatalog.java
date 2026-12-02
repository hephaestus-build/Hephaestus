package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's agreed check-ins and their occurrences. They are schedules and outcomes, never text: a check-in names its
 * goal by id only. The rows answer to the owner that the person-data job binds.
 *
 * <p>The stores are live: an occurrence that the mentor records between the preview and the erasure goes too. The
 * occurrences go before their check-ins, so that each store counts its own rows.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"mentor_check_in_occurrence", "mentor_check_in"})
public class MentorCheckInPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "mentor_check_in_occurrence",
                        "mentor_check_in_occurrence",
                        "t.account_id = :account",
                        "id,check_in_id,due_key,due_at,outcome,reason,created_at",
                        "id",
                        "",
                        385),
                new LiveJdbcPersonDataStore(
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
