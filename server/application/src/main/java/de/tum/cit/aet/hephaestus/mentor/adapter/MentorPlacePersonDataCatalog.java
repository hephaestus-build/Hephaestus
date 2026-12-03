package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A person's places, their messages and their votes on the mentor's answers. A message holds text: the person's app question, or the mentor's answer to
 * them, so the export carries it. The rows answer to the owner that the person-data job binds, also the places of a
 * workspace that the person left.
 *
 * <p>The stores are live: a message or vote recorded between the preview and the erasure goes too. The votes go before
 * their messages, and the messages before their places, so that each store counts its own rows. Before it deletes, the
 * vote and message steps lock the person's messages by id, and the place step their messages and then their places, in
 * the order of every mentor eraser. A workspace purge then waits instead of deadlocking.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"mentor_answer_vote", "mentor_message", "mentor_place"})
public class MentorPlacePersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new PlaceStore("mentor_answer_vote", "id,answer_id,vote,updated_at", 384),
                new PlaceStore(
                        "mentor_message",
                        "id,place_id,seq,kind,native_id,request_id,parent_message_id,text,page_context,created_at",
                        387),
                new PlaceStore(
                        "mentor_place", "id,kind,workspace_id,binding_id,container_id,thread_root,created_at", 388));
    }

    private final class PlaceStore extends LiveJdbcPersonDataStore {
        private final boolean place;

        PlaceStore(String table, String columns, int order) {
            super(jdbc, mapper, table, table, "t.account_id = :account", columns, "id", "", order);
            this.place = table.equals("mentor_place");
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            Long account = frozenScope.accountId();
            if (account != null) {
                var bound = Map.of("account", account);
                jdbc.queryForList(
                        "SELECT id FROM mentor_message WHERE account_id = :account ORDER BY id FOR UPDATE",
                        bound,
                        UUID.class);
                if (place) {
                    jdbc.queryForList(
                            "SELECT id FROM mentor_place WHERE account_id = :account ORDER BY id FOR UPDATE",
                            bound,
                            UUID.class);
                }
            }
            return super.erase(selection, frozenScope);
        }
    }
}
