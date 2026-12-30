package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineReaderSync {
    private final GitProviderRegistry providers;
    private final Removals removals;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineCollectionRepository collections;
    private final OutlineDocumentRepository documents;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void confirm(Access grant, Selection selection, String subject, List<OutlineDocumentSnapshot> listed) {
        if (listed.isEmpty()) return;
        var provider = providers.findProviderId("OUTLINE", grant.serverUrl());
        if (provider.isEmpty()
                || !removals.holdForWrite(List.of(new PersonIdentity(provider.get(), subject, grant.teamId())))) return;
        long workspace = grant.workspaceId();
        if (!locks.share(workspace, ConnectionFencingToken.from(grant.grant()))) return;
        fence.check();
        var registration = collections.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                workspace, grant.connectionId(), selection.collectionId());
        if (registration.isEmpty()
                || !registration
                        .get()
                        .confirmReader(
                                selection,
                                subject,
                                grant.grant().lifecycleGeneration(),
                                grant.grant().credentialGeneration())) return;
        documents.confirmListed(
                workspace,
                grant.connectionId(),
                selection.collectionId(),
                selection.registrationId(),
                selection.generation(),
                listed.stream().map(OutlineDocumentSnapshot::id).toArray(Long[]::new),
                listed.stream().map(OutlineDocumentSnapshot::version).toArray(Long[]::new));
    }
}
