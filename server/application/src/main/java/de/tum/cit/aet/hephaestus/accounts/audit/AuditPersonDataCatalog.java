package de.tum.cit.aet.hephaestus.accounts.audit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AuditPersonDataCatalog implements PersonDataCatalog.AccountStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;
    private final ConfigAuditScopes scopes;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                ActorStore.inOrganizations(
                        places,
                        new AuditRows(
                                "config_audit_event",
                                "t.actor_account_id = :account",
                                "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                                "actor_account_id=NULL,old_value=NULL,new_value=NULL")),
                ActorStore.inOrganizations(
                        places,
                        new AuditRows(
                                "config_audit_event_acting_account",
                                "t.acting_account_id = :account",
                                "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys",
                                "acting_account_id=NULL,old_value=NULL,new_value=NULL")),
                new AuditRows(
                        "config_audit_event_membership_subject",
                        "(t.entity_type='WORKSPACE_ROLE' AND t.entity_id=CAST(:account AS text)) OR"
                                + " (t.entity_type='ACTIVITY_AUTOMATION' AND t.entity_id IN (SELECT"
                                + " u::text FROM unnest(:users) u))",
                        "id,occurred_at,workspace_id,entity_type,entity_id,action,changed_keys,old_value,new_value",
                        "entity_id='ERASED'"));
    }

    /** Event ids are unique across the table, including the events that have no workspace. */
    private final class AuditRows extends JdbcPersonDataStore {
        AuditRows(String name, String predicate, String columns, String redaction) {
            super(
                    AuditPersonDataCatalog.this.jdbc,
                    AuditPersonDataCatalog.this.mapper,
                    name,
                    "config_audit_event",
                    predicate,
                    columns,
                    "id",
                    redaction);
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            var keys = new ArrayList<PersonDataSelection.RowKey>();
            scopes.visit(_ -> keys.addAll(super.select(person).rows()));
            return new PersonDataSelection(keys);
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope person) {
            var rows = new ArrayList<JsonNode>();
            scopes.visit(_ -> rows.addAll(super.export(selection, person)));
            return List.copyOf(rows);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope person) {
            long[] erased = {0};
            scopes.visit(_ -> erased[0] += super.erase(selection, person));
            return erased[0];
        }
    }
}
