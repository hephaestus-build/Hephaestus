package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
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
@PersonDataStores({
    "auth_event",
    "config_audit_event",
    "config_audit_event_acting_account",
    "config_audit_event_membership_subject",
    PlatformPersonDataCatalog.REQUEST,
    "person_data_request_administration",
    "person_data_store_administration",
    "identity_restriction"
})
public class PlatformPersonDataCatalog implements PersonDataCatalog {
    /** Holds the requests about a person, the one that selects it included. */
    public static final String REQUEST = "person_data_request";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new PersonDataStoreAdministrationContributor(jdbc, mapper),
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
                                                + "'user_agent',CASE WHEN " + own + " THEN t.user_agent END)::text",
                                        "auth_event t",
                                        selection)
                                .stream()
                                .sorted(Comparator.comparing(
                                        row -> row.path("id").asString()))
                                .toList();
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "config_audit_event",
                        "config_audit_event",
                        "t.actor_account_id = :account",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                        "id",
                        "actor_account_id=NULL,old_value=NULL,new_value=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "config_audit_event_acting_account",
                        "config_audit_event",
                        "t.acting_account_id = :account",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                        "id",
                        "acting_account_id=NULL,old_value=NULL,new_value=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "config_audit_event_membership_subject",
                        "config_audit_event",
                        "(t.entity_type='WORKSPACE_ROLE' AND t.entity_id=CAST(:account AS text)) OR"
                                + " (t.entity_type='ACTIVITY_AUTOMATION' AND t.entity_id IN (SELECT"
                                + " u::text FROM unnest(:users) u))",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys,old_value,new_value",
                        "id",
                        "entity_id='ERASED'"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        REQUEST,
                        "person_data_request",
                        "t.scope_json IS NOT NULL AND"
                                + " ((t.scope_json::jsonb)->>'accountId'=CAST(:account AS text) OR"
                                + " EXISTS(SELECT 1 FROM"
                                + " jsonb_array_elements((t.scope_json::jsonb)->'identities') stored"
                                + " JOIN jsonb_array_elements(CAST(:identities AS jsonb)) chosen ON"
                                + " stored=chosen))",
                        "id,state,created_at,expires_at,completed_at,completed_json,failure_code",
                        "id",
                        "scope_json=CASE WHEN state IN ('ERASING','FAILED') THEN scope_json"
                                + " END,selections_json=CASE WHEN state IN ('ERASING','FAILED') THEN"
                                + " selections_json END") {
                    // An open erasure, such as the one that asks, needs its scope until it is complete.
                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        return selectAlso(person, "t.state NOT IN ('ERASING','FAILED')");
                    }
                },
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "person_data_request_administration",
                        "person_data_request",
                        "t.administrator_account_id=:account",
                        "id,administrator_account_id,state,created_at,expires_at,completed_at",
                        "id,administrator_account_id",
                        "administrator_account_id=NULL,version=version+1"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "identity_restriction",
                        "identity_restriction",
                        "EXISTS(SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))"
                                + " i(\"serverId\" bigint,subject text,\"teamId\" text) WHERE"
                                + " i.\"serverId\"=t.server_id AND i.subject=t.provider_user_key"
                                + " AND COALESCE(i.\"teamId\",'')=t.provider_team_id)",
                        "id,server_id,provider_user_key,provider_team_id,kind",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        return 0;
                    }

                    // The restriction keeps out new data of the person, and the request releases it when it is
                    // complete.
                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        return new PersonDataSelection(List.of());
                    }
                });
    }
}
