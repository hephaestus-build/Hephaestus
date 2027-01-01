package de.tum.cit.aet.hephaestus.work.integrations.outline.sync;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores why people can open a collection. The list explains access and never grants it: nothing reads it to decide
 * who may open a document.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineMembershipSync {
    private final GitProviderRegistry providers;
    private final AccountIdentityQuery identities;
    private final Removals removals;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineCollectionRepository collections;
    private final OutlineMembershipRepository listings;
    private final OutlineDocumentAccessSync documents;

    /** What Outline listed for one collection: complete, and with each person that it names. */
    record Memberships(CollectionAccess access, Map<String, List<String>> groupMembers) {
        Set<String> subjects() {
            var subjects = new LinkedHashSet<String>();
            access.people().forEach(person -> subjects.add(person.subject()));
            groupMembers.values().forEach(subjects::addAll);
            return subjects;
        }
    }

    /**
     * Asks Outline outside a transaction. {@code groups} keeps the members of a group for the other collections of the
     * pass. One list that Outline refused or did not complete gives no answer, and the stored list stays as it is.
     */
    static Optional<Memberships> list(
            OutlineContent content,
            Access grant,
            String collectionId,
            Mode mode,
            Map<String, Optional<List<String>>> groups) {
        var access = content.collectionAccess(grant, collectionId, mode).orElse(null);
        if (access == null) return Optional.empty();
        var members = new LinkedHashMap<String, List<String>>();
        for (var group : access.groups()) {
            var listed = groups.computeIfAbsent(group.id(), id -> content.groupMembers(grant, id, mode));
            if (listed.isEmpty()) return Optional.empty();
            members.put(group.id(), listed.get());
        }
        return Optional.of(new Memberships(access, members));
    }

    /**
     * Keeps only the people who linked this Outline account. The locks of the people come first, then the connection and
     * the collection: the order of {@link OutlineDocumentAccessSync#activity}. The links and the removals are read again under
     * the locks, so an erasure or an unlink that committed during the listing is not written back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Set<Long>> store(
            Access grant,
            Selection selection,
            Instant requestedAt,
            Memberships listed,
            Map<OutlineDocumentSnapshot, List<DocumentUser>> users) {
        var provider = providers.findProviderId("OUTLINE", grant.serverUrl()).orElse(null);
        if (provider == null) return Optional.empty();
        String team = grant.teamId();
        var subjects = new LinkedHashSet<>(listed.subjects());
        users.values().forEach(page -> page.forEach(user -> subjects.add(user.id())));
        var candidates = identities.resolveActiveAccountIds(provider, subjects, team).keySet().stream()
                .sorted()
                .toList();
        removals.holdBeforeAdmission(candidates.stream()
                .map(subject -> new PersonIdentity(provider, subject, team))
                .toList());
        var links = identities.holdActiveLinks(provider, candidates, team).entrySet().stream()
                .filter(entry -> !removals.isRemoved(provider, entry.getKey(), team))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return Optional.empty();
        fence.check();
        var collection = collections
                .findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        grant.workspaceId(), grant.connectionId(), selection.collectionId())
                .orElse(null);
        if (collection == null) return Optional.empty();
        if (!collection.isEnabled() || collection.getArchivedAt() != null || !selection.equals(collection.selection()))
            return Optional.empty();
        if (collection.getMembershipsSyncedAt() != null
                && !collection.getMembershipsSyncedAt().isBefore(requestedAt)) return Optional.empty();
        var checked = collection.getReadersSyncedAt();
        if (checked == null
                || checked.isAfter(requestedAt)
                || !collection.confirmAccess(
                        selection,
                        grant.grant().lifecycleGeneration(),
                        grant.grant().credentialGeneration())) return Optional.empty();
        listings.replace(collection, requestedAt, listed.access(), listed.groupMembers(), links);
        return Optional.of(documents.confirm(grant, selection, requestedAt, users, links));
    }
}
