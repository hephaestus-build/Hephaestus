package de.tum.cit.aet.hephaestus.accounts.audit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"config_audit_event", "config_audit_event_acting_account", "config_audit_event_membership_subject"})
public class AuditPersonDataCatalog implements PersonDataCatalog.AccountStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                ActorStore.inOrganizations(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "config_audit_event",
                                "config_audit_event",
                                "t.actor_account_id = :account",
                                "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                                "id",
                                "actor_account_id=NULL,old_value=NULL,new_value=NULL")),
                ActorStore.inOrganizations(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "config_audit_event_acting_account",
                                "config_audit_event",
                                "t.acting_account_id = :account",
                                "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                                "id",
                                "acting_account_id=NULL,old_value=NULL,new_value=NULL")),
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
                        "entity_id='ERASED'"));
    }
}
