package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentUsers;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.ApplicationContext;

public final class OutlineListingFixture {
    private OutlineListingFixture() {}

    /** Read one page from a fake server and commit the same proof as the scheduled sync. */
    public static void refresh(
            ApplicationContext beans,
            Access grant,
            OutlineCollection collection,
            OutlineDocumentSnapshot document,
            List<DocumentUser> readers) {
        var client = mock(OutlineContent.class);
        when(client.collectionAccess(grant, collection.getCollectionId(), Mode.JOB))
                .thenReturn(Optional.of(new CollectionAccess(List.of(), List.of())));
        when(client.listDocumentUsers(grant, document.documentId(), null, Mode.JOB))
                .thenReturn(readers);
        var now = beans.getBean(OutlineCollectionRepository.class).databaseNow();
        var groups = new HashMap<String, Optional<List<String>>>();
        var access = OutlineDocumentUsers.collection(client, grant, collection.getCollectionId(), Mode.JOB, groups)
                .orElseThrow();
        var users = OutlineDocumentUsers.list(
                        client,
                        grant,
                        Mode.JOB,
                        document.documentId(),
                        null,
                        collection.getPermission(),
                        access.subjects(),
                        groups)
                .orElseThrow();
        assertThat(beans.getBean(OutlineMembershipSync.class)
                        .store(grant, collection.selection(), now, access, Map.of(document, users))
                        .orElseThrow())
                .containsExactly(document.id());
    }
}
