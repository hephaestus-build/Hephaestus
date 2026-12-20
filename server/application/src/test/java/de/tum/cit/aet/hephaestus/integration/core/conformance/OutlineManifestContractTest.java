package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.outline.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.integration.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.integration.outline.documentation.OutlineDocumentProjector;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.integration.outline.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.integration.outline.manifest.OutlineManifest;
import de.tum.cit.aet.hephaestus.integration.outline.webhook.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.integration.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integration.docs.item.DocumentItemDescriptor;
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
        return new OutlineManifest(true);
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
        return new ConnectionConfig.OutlineConfig(origin(), "sub", null, Set.of());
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
        var connections = mock(ConnectionService.class);
        when(connections.findInWorkspace(anyLong(), eq(connection.getId()))).thenReturn(Optional.of(connection));
        var providers = mock(GitProviderRegistry.class);
        when(providers.findProviderId("OUTLINE", origin())).thenReturn(Optional.of(19L));
        var suppression = mock(PersonProcessingSuppression.class);
        var permission = new OutlineDocumentPermission(
                documents,
                connections,
                providers,
                mock(PersonIdentityResolver.class),
                mock(AccountDirectory.class),
                suppression,
                new OutlineOriginPolicy(Set.of(origin())));
        var reader = new DocumentItemSource(
                documents,
                mock(OutlineDocumentProjector.class),
                mock(DocumentContentSource.class),
                new ObjectMapper(),
                connections,
                permission);
        return new Read(
                reader,
                DocumentEvents.DOCUMENT,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(suppression.isSuppressed(19L, "author", "T1")).thenReturn(true);
                        case FOREIGN_INSTANCE -> {
                            var other = "https://other.example";
                            var config = new ConnectionConfig.OutlineConfig(other, "sub", null, Set.of());
                            when(providers.findProviderId("OUTLINE", other)).thenReturn(Optional.of(20L));
                            when(connections.findInWorkspace(anyLong(), eq(connection.getId())))
                                    .thenReturn(Optional.of(activeConnection(connection.getId(), config)));
                        }
                        case SUSPENDED, OTHER_WORKSPACE -> {
                            /* The same stored row must now fail permission. */
                        }
                    }
                },
                () -> verify(documents, never()).save(any()));
    }
}
