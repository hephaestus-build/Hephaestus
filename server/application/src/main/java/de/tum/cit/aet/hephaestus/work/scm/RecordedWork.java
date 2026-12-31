package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople.Role;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RecordedWork implements RecordedScmWork {
    private final WorkPeople work;
    private final RecordedWorkRepository records;

    @Override
    public Map<Long, Set<Long>> peopleOn(Collection<Long> itemIds) {
        return work.roles(itemIds, EnumSet.allOf(Part.class)).stream()
                .collect(Collectors.groupingBy(
                        Role::itemId, Collectors.mapping(Role::userId, Collectors.toUnmodifiableSet())));
    }

    @Override
    public Set<Long> withUnlinkedAuthors(Collection<Long> itemIds) {
        var unlinked = new HashSet<>(itemIds);
        unlinked.removeAll(work.stored(itemIds).keySet());
        unlinked.addAll(work.changesWithUnlinkedCommitAuthor(itemIds));
        return unlinked;
    }

    @Override
    public Set<Long> repositoriesWithUnlinkedAuthors(Collection<Long> repositoryIds) {
        return repositoryIds.isEmpty()
                ? Set.of()
                : records.findUnlinkedRepositories(repositoryIds.toArray(Long[]::new));
    }

    @Override
    public Set<Long> workspacesOf(PersonScope person) {
        var ids = person.scmArtifactIds();
        return ids.isEmpty() ? Set.of() : records.findWorkspaces(ids.toArray(Long[]::new));
    }

    @Override
    public Optional<Instant> firstStored(long workspaceId, PersonScope person) {
        return Optional.ofNullable(records.findFirstStored(
                workspaceId,
                person.scmArtifactIds().toArray(Long[]::new),
                person.userIds().toArray(Long[]::new)));
    }

    @Override
    public Set<Long> commitRepositoriesOf(PersonScope person) {
        return person.userIds().isEmpty()
                ? Set.of()
                : records.findCommitRepositories(person.userIds().toArray(Long[]::new));
    }

    @Override
    public Set<Long> repositoriesOf(PersonScope person) {
        var repositories = new HashSet<>(commitRepositoriesOf(person));
        work.stored(person.scmArtifactIds()).values().forEach(item -> {
            if (item.repository() != null) repositories.add(item.repository().repositoryId());
        });
        return repositories;
    }
}
