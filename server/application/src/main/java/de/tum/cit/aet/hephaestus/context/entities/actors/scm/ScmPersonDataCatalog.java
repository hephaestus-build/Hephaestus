package de.tum.cit.aet.hephaestus.context.entities.actors.scm;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("provider_user")
public class ScmPersonDataCatalog implements PersonDataCatalog.WorkStores {
    /** Starts the stand-in for the login of an erased person. No provider login holds a colon. */
    static final String ERASED_LOGIN = "erased:";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new StillMatchingJdbcPersonDataStore(
                jdbc,
                mapper,
                "provider_user",
                "provider_user",
                "t.id = ANY(:users)",
                "id,created_at,updated_at,avatar_url,email,html_url,login,name,type,provider_user_key,provider_team_id,server_id",
                "id",
                "login='" + ERASED_LOGIN + "'||t.id::text,name=NULL,email=NULL,avatar_url='',html_url=''",
                false,
                // The step keeps the emptied row, because the team's work still names its author by it.
                "t.login<>'" + ERASED_LOGIN + "'||t.id::text OR t.name IS NOT NULL"
                        + " OR t.email IS NOT NULL OR t.avatar_url<>'' OR t.html_url<>''"));
    }
}
