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
 * A person's places and their messages. A message holds text: the person's app question, or the mentor's answer to
 * them, so the export carries it. The rows answer to the owner that the person-data job binds, also the places of a
 * workspace that the person left.
 *
 * <p>The stores are live: a message recorded between the preview and the erasure goes too. The messages go before
 * their places, so that each store counts its own rows.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"mentor_message", "mentor_place"})
public class MentorPlacePersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "mentor_message",
                        "mentor_message",
                        "t.account_id = :account",
                        "id,place_id,seq,kind,native_id,request_id,parent_message_id,text,page_context,created_at",
                        "id",
                        "",
                        387),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "mentor_place",
                        "mentor_place",
                        "t.account_id = :account",
                        "id,kind,workspace_id,binding_id,container_id,thread_root,created_at",
                        "id",
                        "",
                        388));
    }
}
