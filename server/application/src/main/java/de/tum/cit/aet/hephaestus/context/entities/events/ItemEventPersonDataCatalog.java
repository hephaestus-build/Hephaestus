package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacesStore;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemEventPersonDataCatalog implements PersonDataCatalog.WorkStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        // A person sees the time of the act, or the time when Hephaestus recorded it if the provider gave none.
        return List.of(
                new WorkspacesStore.StillMatching(
                        places,
                        new StillMatchingJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "item_event",
                                "item_event",
                                "t.actor_user_id = ANY(:users)",
                                "id,workspace_id,item_id,name,part_type,part_key,item_version,occurred_at,recorded_at,found_by,stop_reason,pin_due_at,requested_by_id,actor_user_id",
                                "workspace_id,id",
                                "actor_user_id=NULL")),
                new WorkspacesStore.StillMatching(
                        places,
                        new StillMatchingJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "item_event_on_behalf_of",
                                "item_event",
                                "t.on_behalf_of_user_id = ANY(:users)",
                                "id,workspace_id,item_id,name,occurred_at,recorded_at,on_behalf_of_user_id",
                                "workspace_id,id",
                                "on_behalf_of_user_id=NULL")),
                new WorkspacesStore.StillMatching(
                        places,
                        new StillMatchingJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "item_event_change",
                                "item_event_change",
                                "t.user_id = ANY(:users)",
                                "workspace_id,event_id,n,field,side,user_id",
                                "workspace_id,event_id,n",
                                "user_id=NULL")),
                // Retained occasion evidence copies words and people beyond the actor. It is selected by every person
                // it copied, by mirror user or by the native identity it keeps, so a person whose mirror row is gone
                // is still found. The personal export lists the occasion, not the other people's words. Erasure
                // leaves only the reason why the record is unavailable.
                new WorkspacesStore(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "item_event_evidence",
                                "item_event",
                                "jsonb_typeof(t.evidence->'participants')='array' AND EXISTS (SELECT 1 FROM"
                                        + " jsonb_array_elements(t.evidence->'participants') p"
                                        + " WHERE CAST(p->>'userId' AS bigint) = ANY(:users)"
                                        + " OR EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))"
                                        + " AS i(\"serverId\" bigint,subject text,\"teamId\" text)"
                                        + " WHERE CAST(p->'identity'->>'serverId' AS bigint)=i.\"serverId\""
                                        + " AND p->'identity'->>'subject'=i.subject))",
                                "id,workspace_id,item_id,name,occurred_at,recorded_at,found_by",
                                "workspace_id,id",
                                "evidence=jsonb_build_object('unretained','ERASED')")),
                ActorStore.inWorkspaces(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "item_event_requester",
                                "item_event",
                                "t.requested_by_id = :account",
                                "id,workspace_id,item_id,name,occurred_at,recorded_at,requested_by_id",
                                "workspace_id,id",
                                "requested_by_id=NULL")));
    }
}
