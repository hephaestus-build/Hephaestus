package de.tum.cit.aet.hephaestus.context.privacy.sync;

import de.tum.cit.aet.hephaestus.context.connections.integrations.PersonInDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"provider_event", "provider_event_replay", "provider_event_closure"})
@ErasesColumns("provider_event.subject")
public class ProviderEventPersonDataCatalog implements PersonDataCatalog.ConnectionStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;
    private final List<PersonInDelivery> deliveries;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                // A stored provider delivery copies the words and ids of the people it names. An erasure deletes each
                // one that names one of the person's identities of that provider, in its payload or as its
                // PersonInDelivery says.
                // Names and email addresses do not prove an identity (PersonScope). Erasure includes leased events;
                // their write steps lock the event and check its lease in the business transaction. The export
                // lists the deliveries, not their payloads.
                eventStore(
                        "provider_event",
                        """
                        EXISTS (SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))
                            AS i("serverId" bigint,subject text,"teamId" text)
                            JOIN public.integration_server_view p ON p.id=i."serverId"
                            WHERE p.id=t.server_id AND lower(p.type)=t.provider AND
                        """ + namedInDelivery() + ")",
                        "id,workspace_id,provider,state,error_class,unanswered,received_at,ended_at",
                        ""),
                // The account that replayed a failed event. The event stays; only the attribution goes.
                ActorStore.inOrganizations(
                        places,
                        eventStore(
                                "provider_event_replay",
                                "t.replayed_by = :account",
                                "id,workspace_id,provider,state,replayed_at,replayed_by",
                                "replayed_by=NULL")),
                // The account that closed a failed event. The reason and the time stay.
                ActorStore.inOrganizations(
                        places,
                        eventStore(
                                "provider_event_closure",
                                "t.closed_by = :account",
                                "id,workspace_id,provider,state,closed_at,close_reason,closed_by",
                                "closed_by=NULL")));
    }

    private PersonDataCatalog.Store eventStore(String store, String predicate, String columns, String redaction) {
        return new LiveJdbcPersonDataStore(jdbc, mapper, store, "provider_event", predicate, columns, "id", redaction) {
            // Another admin can replay or close the event after the selection.
            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                return redaction.isEmpty()
                        ? super.export(selection, frozenScope)
                        : exportMatchingScope(selection, frozenScope);
            }

            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                return redaction.isEmpty()
                        ? super.erase(selection, frozenScope)
                        : eraseSelectedStillMatching(selection, frozenScope);
            }

            @Override
            protected String eraseStatement(String where) {
                // A disconnect can hold the same events. Both erasures take them in id order.
                return """
                        WITH locked AS MATERIALIZED (
                            SELECT t.id FROM provider_event t WHERE %s ORDER BY t.id FOR UPDATE OF t
                        )
                        """.formatted(where) + super.eraseStatement("t.id IN (SELECT id FROM locked)");
            }
        };
    }

    private String namedInDelivery() {
        return deliveries.stream()
                .map(delivery -> " WHEN '" + delivery.kind().path() + "' THEN " + delivery.condition())
                .collect(Collectors.joining("", "CASE t.provider", " ELSE " + PersonInDelivery.WHOLE_ID + " END"));
    }
}
