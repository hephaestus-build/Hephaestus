package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.declaration.OutlineManifest;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress.OutlineSubjectParser;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import java.util.List;
import java.util.Optional;
import java.util.Set;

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
                new OutlineDocumentAccess(WORKSPACE, SOURCE, connection.getId(), "author", null, new String[0], null);
        // Simulate a stale row from the wrong workspace. Only the permission check can reject it.
        when(documents.mirrorId(any())).thenReturn(SOURCE);
        when(documents.findAccess(anyLong(), eq(SOURCE))).thenReturn(Optional.of(document));
        var connections = mock(Outline.class);
        when(connections.recorded(anyLong(), eq(connection.getId())))
                .thenAnswer(ignored -> Optional.of(OutlineClientFixture.server(
                        connection.getId(),
                        WORKSPACE,
                        connection.getState() == ConnectionState.ACTIVE,
                        origin(),
                        origin(),
                        connection.getProviderAccountId())));
        var removals = mock(Removals.class);
        var permission = new OutlineDocumentPermission(
                documents,
                connections,
                mock(PersonIdentityResolver.class),
                mock(People.class),
                removals,
                new OutlineOriginPolicy(Set.of(origin())));
        var reader = new DocumentItemSource(documents, connections, permission);
        return new Read(
                reader,
                DocumentEvents.DOCUMENT,
                denial -> {
                    switch (denial) {
                        case ITEM_WITHDRAWN ->
                            when(removals.isRemoved(31L, "author", "T1")).thenReturn(true);
                        case FOREIGN_INSTANCE -> {
                            var other = "https://other.example";
                            when(connections.recorded(anyLong(), eq(connection.getId())))
                                    .thenReturn(Optional.of(OutlineClientFixture.server(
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
