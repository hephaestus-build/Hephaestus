package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceNamespaceErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@ErasesColumns({"connection.token_account_id", "connection.display_name"})
public class IntegrationCoreConnectionPersonDataCatalog implements PersonDataCatalog.ConnectionStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ActorPlaces places;
    private final List<ProviderPersonLookup> people;
    private final IdentityProviderLookup providers;
    private final WorkspaceNamespaceErasure workspaces;
    private final RecordedConnections sources;
    private final ConnectionAccounts connections;
    private final ConnectionsOfOrganization organization;
    private final ErasedNamespaces namespaces;

    @Override
    public List<PersonDataCatalog.Store> contributors() {
        return List.of(
                new InstallationAccountPersonDataStore(
                        mapper, people, providers, workspaces, sources, connections, organization, namespaces),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "connection_member",
                        "connection_member",
                        "t.account_id=:account",
                        "workspace_id,account_id,connection_id",
                        "workspace_id,account_id,connection_id",
                        ""),
                ActorStore.inOrganizations(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "oauth_state_nonce",
                                "oauth_state_nonce",
                                "t.actor_account_id=:account",
                                "workspace_id,kind,issued_at,consumed_at,actor_account_id",
                                "nonce",
                                "")),
                ActorStore.inWorkspaces(
                        places,
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "connection_audit",
                                "connection_audit",
                                "t.actor_account_id = :account",
                                "id,workspace_id,connection_id,event_type,from_state,to_state,actor_kind,actor_ref,actor_account_id,correlation_id,detail,occurred_at",
                                "id,workspace_id",
                                "actor_account_id=NULL,actor_ref=NULL,detail=NULL")),
                // The admin who paused a connection. The pause stays; only the attribution goes.
                ActorStore.inWorkspaces(
                        places,
                        new LiveJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "connection_pause",
                                "connection",
                                "t.paused_by = :account",
                                "id,workspace_id,kind,paused_at,paused_by",
                                "id,workspace_id",
                                "paused_by=NULL")));
    }
}
