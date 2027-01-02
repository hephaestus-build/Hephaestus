package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class SlackPersonSourceIdentityContributor implements SourcePeople.Indexed {
    private final SlackThreadRepository repository;
    private final SlackParticipantConsentRepository consent;
    private final ActorPlaces places;

    @Override
    public Map<ItemRef, Long> selectedSources(long workspaceId, List<ItemRef> items) {
        Map<ItemRef, Long> found = new LinkedHashMap<>();
        for (var item : items) {
            if (item.workspaceId() != workspaceId) continue;
            var thread = repository.threadId(item);
            if (thread != null) found.put(item, thread);
        }
        return found;
    }

    @Override
    public boolean withholdsCopy(
            long workspaceId, Instant requestedAt, Supplier<Optional<List<PersonCopyIdentity>>> people) {
        var copy = people.get();
        if (copy.isEmpty()) return false;
        var subjects = copy.orElseThrow().stream()
                .filter(person -> "SLACK".equals(person.providerType()))
                .distinct()
                .toList();
        return subjects.isEmpty()
                || subjects.stream()
                        .anyMatch(person -> person.teamId() == null
                                || consent.withholdsCopy(workspaceId, person.teamId(), person.subject(), requestedAt));
    }

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.CONVERSATIONS;
    }

    @Override
    public Set<String> itemKinds() {
        return Set.of(ThreadEvents.THREAD.value());
    }

    @Override
    public List<Long> sourceIds(PersonScope person) {
        Set<Long> ids = new TreeSet<>();
        places.inOwnWorkspaces(workspace -> {
            for (var identity : person.identities()) {
                if (identity.teamId() != null)
                    ids.addAll(repository.findPersonSourceIds(
                            workspace, identity.serverId(), identity.subject(), identity.teamId()));
            }
        });
        return List.copyOf(ids);
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long threadId) {
        return repository.findPersonSourceIdentities(workspaceId, threadId).stream()
                .map(row -> new PersonIdentity(row.getServerId(), row.getSubject(), row.getTeamId()))
                .toList();
    }

    /** A thread names people only by their Slack identity. */
    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Map.of();
    }

    /** An erasure deletes the person's messages, so the thread keeps nothing of theirs. */
    @Override
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Set.of();
    }
}
