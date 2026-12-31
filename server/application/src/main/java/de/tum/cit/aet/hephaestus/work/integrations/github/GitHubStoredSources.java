package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSourceRows;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredSources;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class GitHubStoredSources implements ToolStoredSources {
    private final GitHubStoredSourceRepository rows;

    @Override
    public List<StoredSource> sources(Collection<Long> ids) {
        return rows.findSources(ids).stream().map(StoredSourceRows.Row::source).toList();
    }

    @Override
    public Optional<Long> numbered(long repositoryId, ItemKind kind, int number) {
        return kind.equals(ScmItemEvents.PULL_REQUEST)
                ? rows.findChange(repositoryId, number)
                : rows.findIssue(repositoryId, number);
    }

    @Override
    public List<Long> live(long repositoryId, ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST)
                ? rows.findLiveChanges(repositoryId)
                : rows.findLiveIssues(repositoryId);
    }

    @Override
    public List<Closing> closings(Collection<Long> workIds) {
        return rows.findClosings(workIds);
    }
}
