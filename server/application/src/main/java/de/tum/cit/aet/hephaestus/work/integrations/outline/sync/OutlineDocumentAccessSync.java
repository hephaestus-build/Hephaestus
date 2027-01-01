package de.tum.cit.aet.hephaestus.work.integrations.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineActivityService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
class OutlineDocumentAccessSync {
    private final GitProviderRegistry providers;
    private final Removals removals;
    private final OutlineMembershipRepository memberships;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineCollectionRepository collections;
    private final OutlineDocumentRepository documents;
    private final ItemIndexService items;
    private final OutlineActivityService activity;

    @Transactional(propagation = Propagation.MANDATORY)
    public Set<Long> confirm(
            Access grant,
            Selection selection,
            Instant requestedAt,
            Map<OutlineDocumentSnapshot, List<DocumentUser>> users,
            Map<String, Long> links) {
        var listed = users.keySet();
        if (listed.isEmpty()) return Set.of();
        long workspace = grant.workspaceId();
        var stamped = documents.confirmListed(
                workspace,
                grant.connectionId(),
                selection,
                listed.stream().map(OutlineDocumentSnapshot::id).toArray(Long[]::new),
                listed.stream().map(OutlineDocumentSnapshot::version).toArray(Long[]::new));
        var ids = Set.copyOf(stamped);
        users.forEach((doc, readers) -> {
            if (ids.contains(doc.id()))
                memberships.replaceUsers(workspace, grant.connectionId(), doc, requestedAt, readers, links);
        });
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
                        new ItemRegistration(workspace, DocumentEvents.DOCUMENT, id, null), grant.connectionId());
        }
        return ids;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void activity(
            Access grant,
            Selection selection,
            OutlineDocumentSnapshot document,
            Optional<List<Comment>> comments,
            Optional<List<Revision>> revisions, long expectedVersion, EventSteps steps) {
        if (comments.isEmpty() && revisions.isEmpty()) return;
        var provider = providers.findProviderId("OUTLINE", grant.serverUrl());
        if (provider.isEmpty()) return;
        var people = new HashSet<String>();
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
                || !current.get()
                        .confirmAccess(
                                selection,
                                grant.grant().lifecycleGeneration(),
                                grant.grant().credentialGeneration())) return;
        if (steps.claim("outline.activity." + grant.connectionId() + "." + document.documentId()))
            activity.replace(grant, selection, document, expectedVersion, comments, revisions);
    }
}
