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
 * A person's contact settings for the mentor: choices, never text. The row answers to the owner that the person-data
 * job binds. The store is live: a save between the preview and the erasure goes too.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("mentor_contact_settings")
public class MentorContactSettingsPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "mentor_contact_settings",
                "mentor_contact_settings",
                "t.account_id = :account",
                "account_id,initiative,preferred_route,paused,revision,created_at,updated_at",
                "account_id",
                "",
                387));
    }
}
