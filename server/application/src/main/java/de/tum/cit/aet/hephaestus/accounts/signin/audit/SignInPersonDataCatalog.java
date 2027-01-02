package de.tum.cit.aet.hephaestus.accounts.signin.audit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SignInPersonDataCatalog implements PersonDataCatalog.AccountStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                ActorStore.inOrganizations(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "auth_event",
                                "auth_event",
                                "t.account_id = :account OR t.acting_account_id = :account",
                                "id,occurred_at,event_type,result,failure_reason,server_id,workspace_id,ip_inet,user_agent",
                                "id,occurred_at",
                                "ip_inet=NULL,user_agent=NULL,details=NULL,account_id=CASE WHEN"
                                        + " account_id=:account THEN NULL ELSE account_id"
                                        + " END,acting_account_id=CASE WHEN acting_account_id=:account THEN"
                                        + " NULL ELSE acting_account_id END") {
                            // A person's export includes the address and browser only for their own requests.
                            @Override
                            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                                long account = Objects.requireNonNullElse(frozenScope.accountId(), -1L);
                                String own = "COALESCE(t.acting_account_id,t.account_id)=" + account;
                                return querySelected(
                                                "jsonb_build_object('id',t.id,'occurred_at',t.occurred_at,'event_type',"
                                                        + "t.event_type,'result',t.result,'failure_reason',t.failure_reason,"
                                                        + "'server_id',t.server_id,'workspace_id',t.workspace_id,"
                                                        + "'ip_inet',CASE WHEN " + own + " THEN t.ip_inet END,"
                                                        + "'user_agent',CASE WHEN " + own
                                                        + " THEN t.user_agent END)::text",
                                                "auth_event t",
                                                selection)
                                        .stream()
                                        .sorted(Comparator.comparing(
                                                row -> row.path("id").asString()))
                                        .toList();
                            }
                        }),
                // The download of a copy names the person by identity, because they have no account. An admin can
                // download it and then erase from the same preview.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "auth_event_copied_person",
                        "auth_event",
                        // Only these events have details that are surely JSON.
                        "CASE WHEN t.event_type='PERSON_DATA_EXPORTED' THEN EXISTS(SELECT 1 FROM"
                                + " jsonb_array_elements(t.details::jsonb->'identities') stored"
                                + " JOIN jsonb_array_elements(CAST(:identities AS jsonb)) chosen ON"
                                + " stored=chosen) ELSE false END",
                        "id,occurred_at,event_type",
                        "id,occurred_at",
                        "details=NULL"));
    }
}
