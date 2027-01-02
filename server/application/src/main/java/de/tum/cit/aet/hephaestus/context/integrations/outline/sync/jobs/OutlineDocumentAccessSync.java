package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineDocumentOpened;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
    private final Removals removals;
    private final OutlineMembershipRepository memberships;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineCollectionRepository collections;
    private final OutlineDocumentRepository documents;
    private final OutlineActivityRepository activity;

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
        return ids;
    }

    /** False when the connection of the grant ended, so that the caller stops. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean tried(Access grant, long document) {
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return false;
        activity.tried(grant.workspaceId(), grant.connectionId(), document);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void next(Access grant, long document) {
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return;
        activity.next(grant.workspaceId(), grant.connectionId(), document);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean opened(OutlineDocumentOpened document) {
        return activity.opened(document.workspaceId(), document.connectionId(), document.id());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void missedComments(Access grant, long document) {
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return;
        activity.missedComments(grant.workspaceId(), grant.connectionId(), document);
    }

    /** False when the lists that Outline returned were not stored. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean activity(
            Access grant,
            Selection selection,
            OutlineDocumentSnapshot document,
            Optional<List<Comment>> comments,
            Optional<List<Revision>> revisions,
            long expectedVersion,
            EventSteps steps) {
        if (comments.isEmpty() && revisions.isEmpty()) return false;
        var people = new HashSet<String>();
        comments.ifPresent(page -> page.forEach(comment -> {
            people.add(comment.author());
            if (comment.resolver() != null) people.add(comment.resolver());
        }));
        revisions.ifPresent(page -> page.forEach(revision -> people.add(revision.author())));
        if (!removals.holdForWrite(people.stream()
                .map(subject -> new PersonIdentity(grant.serverId(), subject, grant.teamId()))
                .toList())) return false;
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return false;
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
                                grant.grant().credentialGeneration())) return false;
        if (!steps.claim("outline.activity." + grant.connectionId() + "." + document.documentId())) return true;
        return activity.replace(grant, selection, document, expectedVersion, comments, revisions);
    }
}
