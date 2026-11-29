package de.tum.cit.aet.hephaestus.conversation.adapter;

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
 * The person's own words in the review discussions of their project teams (ADR 0165). An erasure empties each message
 * and removes the name, and the row keeps its position. The database then redacts every mentor message that rests on
 * one.
 *
 * <p>The store is live: a message written between the preview and the request goes too. It runs before the account
 * store, so a replica that does not know it never completes a request that still needs it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("team_message")
public class TeamMessagePersonDataCatalog implements PersonDataCatalog {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "team_message",
                "team_message",
                "t.author_account_id=:account",
                "id,workspace_id,team_id,thread_id,seq,kind,body,created_at",
                "id,workspace_id",
                "author_account_id=NULL,body=NULL,redacted_at=clock_timestamp()",
                -100));
    }
}
