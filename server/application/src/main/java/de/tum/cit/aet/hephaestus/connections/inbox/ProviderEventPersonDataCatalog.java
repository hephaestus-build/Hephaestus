package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.connections.provider.PersonInDelivery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"provider_event", "provider_event_replay"})
@ErasesColumns({"provider_event.subject", "provider_event.author"})
public class ProviderEventPersonDataCatalog implements PersonDataCatalog.ConnectionStores {
    // Scan live inbox matches after source erasure, before the final conversation copy scrub records its receipt.
    private static final int INBOX_ERASURE_ORDER = Integer.MAX_VALUE - 1;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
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
                        "EXISTS (SELECT 1 FROM (" + JdbcPersonDataStore.identitiesWithOrigins()
                                + ") i WHERE i.provider = t.provider AND i.origin = t.source_server_url AND "
                                + namedInDelivery() + ")",
                        "id,workspace_id,provider,state,error_class,received_at,ended_at",
                        ""),
                // The account that replayed a failed event. The event stays; only the attribution goes.
                eventStore(
                        "provider_event_replay",
                        "t.replayed_by = :account",
                        "id,workspace_id,provider,state,replayed_at,replayed_by",
                        "replayed_by=NULL"));
    }

    private PersonDataContributor eventStore(String store, String predicate, String columns, String redaction) {
        return new LiveJdbcPersonDataStore(
                jdbc, mapper, store, "provider_event", predicate, columns, "id", redaction, INBOX_ERASURE_ORDER) {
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
