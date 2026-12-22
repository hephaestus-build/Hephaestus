package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.connections.api.PersonInDelivery;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"oauth_state_nonce", "connection_audit", "provider_event", "provider_event_replay"})
@ErasesColumns("provider_event.subject")
public class IntegrationCoreConnectionPersonDataCatalog implements PersonDataCatalog {
    // Scan live inbox matches after source erasure, before the final conversation copy scrub records its receipt.
    private static final int INBOX_ERASURE_ORDER = Integer.MAX_VALUE - 1;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final List<PersonInDelivery> deliveries;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "oauth_state_nonce",
                        "oauth_state_nonce",
                        "t.actor_account_id=:account",
                        "workspace_id,kind,issued_at,consumed_at,actor_account_id",
                        "nonce",
                        "",
                        100),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "connection_audit",
                        "connection_audit",
                        "t.actor_account_id = :account",
                        "id,connection_id,event_type,from_state,to_state,actor_kind,actor_ref,actor_account_id,correlation_id,detail,occurred_at",
                        "id",
                        "actor_account_id=NULL,actor_ref=NULL,detail=NULL",
                        400),
                // A stored provider delivery copies the words and ids of the people it names. An erasure deletes each
                // one whose payload names one of the person's identities of that provider, as its PersonInDelivery
                // says.
                // Names and email addresses do not prove an identity (PersonScope). Erasure includes leased events;
                // their write steps lock the event and check its lease in the business transaction. The export
                // lists the deliveries, not their payloads.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "provider_event",
                        "provider_event",
                        "EXISTS (SELECT 1 FROM (" + JdbcPersonDataStore.identitiesWithOrigins()
                                + ") i WHERE i.provider = t.provider AND i.origin = t.headers->>'"
                                + ProviderEvent.SOURCE_SERVER_URL + "' AND " + namedInDelivery() + ")",
                        "id,workspace_id,provider,state,error_class,received_at,ended_at",
                        "id",
                        "",
                        INBOX_ERASURE_ORDER),
                // The account that replayed a dead letter. The event stays; only the attribution goes.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "provider_event_replay",
                        "provider_event",
                        "t.replayed_by = :account",
                        "id,workspace_id,provider,state,replayed_at,replayed_by",
                        "id",
                        "replayed_by=NULL",
                        INBOX_ERASURE_ORDER));
    }

    private String namedInDelivery() {
        return deliveries.stream()
                .map(delivery ->
                        " WHEN '" + delivery.kind().name().toLowerCase(Locale.ROOT) + "' THEN " + delivery.condition())
                .collect(Collectors.joining("", "CASE t.provider", " ELSE " + PersonInDelivery.WHOLE_ID + " END"));
    }
}
