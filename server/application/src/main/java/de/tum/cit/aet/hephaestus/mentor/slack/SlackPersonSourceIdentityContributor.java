package de.tum.cit.aet.hephaestus.mentor.slack;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SlackPersonSourceIdentityContributor implements SourcePeople {
    private final SlackThreadRepository repository;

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
        for (var identity : person.identities()) {
            if (identity.teamId() != null)
                ids.addAll(
                        repository.findPersonSourceIds(identity.providerId(), identity.subject(), identity.teamId()));
        }
        return List.copyOf(ids);
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        return repository.findPersonSourceIdentities(workspaceId, sourceId).stream()
                .map(row -> new PersonIdentity(row.getProviderId(), row.getSubject(), row.getTeamId()))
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
