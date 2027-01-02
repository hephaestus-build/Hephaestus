package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommitRecords;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Role;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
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
    private final CommitRecords git;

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
        if (repositoryIds.isEmpty()) return Set.of();
        var ids = repositoryIds.toArray(Long[]::new);
        var unlinked = new HashSet<>(repositoryIds);
        unlinked.removeAll(git.findStoredRepositories(ids));
        unlinked.addAll(git.findUnlinkedRepositories(ids));
        return unlinked;
    }

    @Override
    public List<Stored> showing(long workspaceId, PersonScope person) {
        // A resumed erasure can have deleted the rows that name the person, so the ids of the selection count too.
        var changes = new HashSet<>(person.scmArtifactIds());
        changes.addAll(work.itemsNaming(person.userIds()));
        return records
                .findShowing(
                        workspaceId,
                        changes.toArray(Long[]::new),
                        commitRepositoriesOf(person).toArray(Long[]::new))
                .stream()
                .map(row -> new Stored(row.getItemId(), row.getCode(), row.getSince()))
                .toList();
    }

    @Override
    public Optional<Long> repositoryItem(long workspaceId, long itemId) {
        return records.findRepositoryItem(workspaceId, itemId);
    }

    @Override
    public Set<Long> commitRepositoriesOf(PersonScope person) {
        return person.userIds().isEmpty()
                ? Set.of()
                : git.findCommitRepositories(person.userIds().toArray(Long[]::new));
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
