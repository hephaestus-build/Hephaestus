package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredSources;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The rows behind the items of the tools that share their tables. */
@Component
@RequiredArgsConstructor
class SharedToolStoredSources implements ToolStoredSources {
    private final SharedStoredSourceRepository rows;

    @Override
    public List<StoredSource> sources(Collection<Long> ids) {
        return rows.findSources(ids).stream()
                .map(row -> new StoredSource(
                        row.getId(),
                        new ItemKind(row.getKind()),
                        row.getRepositoryId(),
                        row.getChangeId(),
                        row.getNumber(),
                        row.getTitle(),
                        row.getUrl(),
                        row.getDraft(),
                        row.getDeleted(),
                        row.getHidden(),
                        row.getErased(),
                        row.getCreatedAt(),
                        row.getUpdatedAt(),
                        row.getMergedAt(),
                        row.getRevision()))
                .toList();
    }

    @Override
    public Optional<Long> numbered(long repositoryId, ItemKind kind, int number) {
        return rows.findNumbered(repositoryId, type(kind), number);
    }

    @Override
    public List<Long> live(long repositoryId, ItemKind kind) {
        return rows.findLive(repositoryId, type(kind));
    }

    @Override
    public List<Closing> closings(Collection<Long> workIds) {
        return rows.findClosings(workIds);
    }

    private static String type(ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST) ? "PULL_REQUEST" : "ISSUE";
    }
}
