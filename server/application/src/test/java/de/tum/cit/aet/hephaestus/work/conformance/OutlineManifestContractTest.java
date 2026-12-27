package de.tum.cit.aet.hephaestus.work.conformance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentProjector;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.work.outline.manifest.OutlineManifest;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.ObjectMapper;

/**
 * Constructed as enabled: the suite's rules are about wiring a disabled deployment lacks, not about
 * whether the bean is registered — it is, either way.
 */
class OutlineManifestContractTest extends ReadOnlyManifestContractTest implements EventIntakeContract {

    @Override
    public IntegrationManifest manifest() {
        return new OutlineManifest();
    }

    @Override
    public List<ItemDescriptor> descriptors() {
        return List.of(new DocumentItemDescriptor());
    }

    @Override
    public Webhook webhook() {
        return new Webhook(
                new OutlineSubjectParser(), "outline.sub.documents~publish", "document", DocumentEvents.PUBLISHED);
    }

    @Override
    ConnectionConfig config() {
        return new OutlineConfig(origin(), "T1");
    }

    @Override
    String origin() {
        return "https://docs.example";
    }

    @Override
    Read readableItem(Connection connection) {
        var documents = mock(OutlineDocumentRepository.class);
        var document =
                new OutlineDocumentAccess(WORKSPACE, SOURCE, connection.getId(), "author", null, List.of(), null);
        // Simulate a stale row from the wrong workspace. Only the permission check can reject it.
        when(documents.findAccess(anyLong(), eq(SOURCE))).thenReturn(Optional.of(document));
        var activeServers = mock(DocumentServers.class);
        var connections = mock(DocumentHistory.class);
        when(connections.find(anyLong(), eq(connection.getId())))
                .thenAnswer(ignored -> Optional.of(new DocumentServer(
                        connection.getId(),
                        WORKSPACE,
                        connection.getState() == ConnectionState.ACTIVE,
                        origin(),
                        origin(),
                        connection.getProviderAccountId())));
        var providers = mock(GitProviderRegistry.class);
        when(providers.findProviderId("OUTLINE", origin())).thenReturn(Optional.of(19L));
        var removals = mock(Removals.class);
        var permission = new OutlineDocumentPermission(
                documents,
                activeServers,
                connections,
                providers,
                mock(PersonIdentityResolver.class),
                mock(People.class),
                removals,
                new OutlineOriginPolicy(Set.of(origin())));
        var reader = new DocumentItemSource(
                documents,
                mock(OutlineDocumentProjector.class),
                mock(DocumentContentSource.class),
                new ObjectMapper(),
                activeServers,
                permission);
        return new Read(
                reader,
                DocumentEvents.DOCUMENT,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(removals.isRemoved(19L, "author", "T1")).thenReturn(true);
                        case FOREIGN_INSTANCE -> {
                            var other = "https://other.example";
                            when(providers.findProviderId("OUTLINE", other)).thenReturn(Optional.of(20L));
                            when(connections.find(anyLong(), eq(connection.getId())))
                                    .thenReturn(Optional.of(new DocumentServer(
                                            connection.getId(), WORKSPACE, true, other, other, "T1")));
                        }
                        case DISCONNECTED, OTHER_WORKSPACE -> {
                            /* The same stored row must now fail permission. */
                        }
                    }
                },
                () -> verify(documents, never()).save(any()));
    }
}
