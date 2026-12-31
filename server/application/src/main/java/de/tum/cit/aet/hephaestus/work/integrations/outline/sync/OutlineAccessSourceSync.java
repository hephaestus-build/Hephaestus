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
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.AccessSources;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.GroupAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.PersonAccessSource;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection.Selection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
class OutlineAccessSourceSync {
    private final GitProviderRegistry providers;
    private final AccountIdentityQuery identities;
    private final Removals removals;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final OutlineCollectionRepository collections;

    /** What Outline listed for one collection: complete, and with each person that it names. */
    record Listed(CollectionAccess access, Map<String, List<String>> groupMembers) {
        Set<String> subjects() {
            var subjects = new LinkedHashSet<String>();
            access.people().forEach(person -> subjects.add(person.subject()));
            groupMembers.values().forEach(subjects::addAll);
            return subjects;
        }

        AccessSources accessSources(@Nullable String everyone, Set<String> kept) {
            var people = new ArrayList<PersonAccessSource>();
            for (var person : access.people()) {
                if (kept.contains(person.subject()))
                    people.add(new PersonAccessSource(person.subject(), null, person.permission()));
            }
            var groups = new ArrayList<GroupAccessSource>();
            for (var group : access.groups()) {
                groups.add(new GroupAccessSource(group.id(), group.name(), group.permission()));
                for (String subject : groupMembers.getOrDefault(group.id(), List.of())) {
                    if (kept.contains(subject))
                        people.add(new PersonAccessSource(subject, group.id(), group.permission()));
                }
            }
            return new AccessSources(everyone, List.copyOf(groups), List.copyOf(people));
        }
    }

    /**
     * Asks Outline outside a transaction. {@code groups} keeps the members of a group for the other collections of the
     * pass. One list that Outline refused or did not complete gives no answer, and the stored list stays as it is.
     */
    static Optional<Listed> list(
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
        return Optional.of(new Listed(access, members));
    }

    /**
     * Keeps only the people who linked this Outline account. The locks of the people come first, then the connection and
     * the collection: the order of {@link OutlineReaderSync#activity}. The links and the removals are read again under
     * the locks, so an erasure or an unlink that committed during the listing is not written back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean store(Access grant, Selection selection, @Nullable String everyone, Listed listed) {
        var provider = providers.findProviderId("OUTLINE", grant.serverUrl()).orElse(null);
        if (provider == null) return false;
        String team = grant.teamId();
        var candidates = identities.resolveActiveAccountIds(provider, listed.subjects(), team).keySet().stream()
                .sorted()
                .toList();
        removals.holdBeforeAdmission(candidates.stream()
                .map(subject -> new PersonIdentity(provider, subject, team))
                .toList());
        if (!locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant()))) return false;
        fence.check();
        var collection = collections
                .findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        grant.workspaceId(), grant.connectionId(), selection.collectionId())
                .orElse(null);
        if (collection == null) return false;
        var kept = identities.resolveActiveAccountIds(provider, candidates, team).keySet().stream()
                .filter(subject -> !removals.isRemoved(provider, subject, team))
                .collect(Collectors.toUnmodifiableSet());
        if (!collection.recordAccessSources(selection, listed.accessSources(everyone, kept), collections.databaseNow()))
            return false;
        collections.saveAndFlush(collection);
        return true;
    }
}
