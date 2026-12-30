package de.tum.cit.aet.hephaestus.work.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineActivityStore;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private final ItemIndexService items;
    private final OutlineActivityStore activity;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Set<Long> confirm(Access grant, Selection selection, String subject, List<OutlineDocumentSnapshot> listed) {
        if (listed.isEmpty()) return Set.of();
        var provider = providers.findProviderId("OUTLINE", grant.serverUrl());
        if (provider.isEmpty()
                || !removals.holdForWrite(List.of(new PersonIdentity(provider.get(), subject, grant.teamId()))))
            return Set.of();
        long workspace = grant.workspaceId();
        if (!locks.share(workspace, ConnectionFencingToken.from(grant.grant()))) return Set.of();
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
                                grant.grant().credentialGeneration())) return Set.of();
        var stamped = documents.confirmListed(
                workspace,
                grant.connectionId(),
                selection.collectionId(),
                selection.registrationId(),
                selection.generation(),
                listed.stream().map(OutlineDocumentSnapshot::id).toArray(Long[]::new),
                listed.stream().map(OutlineDocumentSnapshot::version).toArray(Long[]::new));
        var known = items.idsOfSources(
                        workspace,
                        stamped.stream()
                                .map(id -> new ItemIndexService.Source(
                                        DocumentEvents.DOCUMENT.value(), id, grant.connectionId()))
                                .toList())
                .values();
        var existing = new HashSet<>(known);
        for (long id : stamped.stream().sorted().toList()) {
            if (!existing.contains(
                    new ItemIndexService.Source(DocumentEvents.DOCUMENT.value(), id, grant.connectionId())))
                items.importRoot(
                        new ItemRegistration(workspace, DocumentEvents.DOCUMENT, id, null, null), grant.connectionId());
        }
        return Set.copyOf(stamped);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void activity(
            Access grant,
            Selection selection,
            String reader,
            OutlineDocumentSnapshot document,
            Optional<List<Comment>> comments,
            Optional<List<Revision>> revisions) {
        if (comments.isEmpty() && revisions.isEmpty()) return;
        var provider = providers.findProviderId("OUTLINE", grant.serverUrl());
        if (provider.isEmpty()) return;
        var people = new HashSet<String>();
        people.add(reader);
        comments.ifPresent(page -> page.forEach(comment -> {
            people.add(comment.author());
            if (comment.resolver() != null) people.add(comment.resolver());
        }));
        revisions.ifPresent(page -> page.forEach(revision -> people.add(revision.author())));
        if (!removals.holdForWrite(people.stream()
                .map(subject -> new PersonIdentity(provider.get(), subject, grant.teamId()))
                .toList())) return;
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return;
        fence.check();
        var current = collections.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                grant.workspaceId(), grant.connectionId(), selection.collectionId());
        if (current.isEmpty()
                || !selection.equals(current.get().selection())
                || !current.get().isEnabled()
                || !reader.equals(current.get().getReaderSubject())) return;
        activity.replace(grant, selection, document, comments, revisions);
    }
}
