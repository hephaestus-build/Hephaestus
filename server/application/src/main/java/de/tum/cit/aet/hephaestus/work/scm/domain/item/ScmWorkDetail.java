package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkDetail {
    private static final int LIMIT = 100;
    private final ScmItemReferences items;
    private final ScmReferences references;
    private final ScmWorkDetailRepository rows;

    public record Read(
            WorkItemDTO work,
            @Nullable String body,
            List<LabelInfoDTO> labels,
            @Nullable String sourceBranch,
            @Nullable String targetBranch,
            List<SourceOccurrenceDTO> history,
            int omitted) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Read> read(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        boolean pull = item.kind().equals(ScmItemEvents.PULL_REQUEST);
        if (!pull && !item.kind().equals(ScmItemEvents.ISSUE)) return Optional.empty();
        var source = item.sourceId();
        var connection = item.connectionId();
        var current =
                items.preview(item.workspaceId(), accountId, List.of(item)).get(item.itemId());
        if (source == null
                || connection == null
                || current == null
                || !reference.id().equals(source.toString())
                || !reference.equals(current.reference())
                || !Objects.equals(revision, current.revision())) throw unavailable();
        var row = rows.work(item.workspaceId(), item.itemId(), connection, source)
                .orElseThrow(ScmWorkDetail::unavailable);
        var page = references.page(item.workspaceId()).onConnection(connection);
        var place = page.repository(row.providerId(), row.repositoryId(), row.path(), row.url());
        if (!(place instanceof Visible repo) || !repo.asPlace().equals(reference.place())) throw unavailable();
        var repository = new RepositoryInfoDTO(row.repositoryId(), repo, null, null, false);
        var author = row.authorId() == null || row.login() == null
                ? null
                : new UserInfoDTO(
                        row.authorId(),
                        row.login(),
                        page.person(
                                row.providerId(),
                                row.authorId(),
                                row.login(),
                                row.name(),
                                row.avatar(),
                                row.profile()));
        var work = new WorkItemDTO(
                source,
                pull ? WorkItemDTO.WorkItemType.PULL_REQUEST : WorkItemDTO.WorkItemType.ISSUE,
                row.state(),
                Boolean.TRUE.equals(row.draft()),
                row.decision(),
                row.currentChecks(),
                repository,
                author,
                row.createdAt(),
                row.updatedAt(),
                null,
                null,
                reference);
        var labels = rows.labels(item.workspaceId(), item.itemId(), connection).stream()
                .map(tag -> LabelInfoDTO.of(tag.id(), tag.name(), tag.color(), repository, false))
                .toList();
        var events = rows.history(
                item.workspaceId(), connection, source, row.providerId(), ActivityKind.storedEventTypes(), LIMIT);
        var history = events.stream()
                .map(event -> {
                    ProviderReference actor = event.actorId() == null || event.login() == null
                            ? null
                            : page.person(
                                    row.providerId(),
                                    event.actorId(),
                                    event.login(),
                                    event.name(),
                                    event.avatar(),
                                    event.profile());
                    var kind = ActivityKind.of(ActivityEventType.valueOf(event.kind()))
                            .orElseThrow();
                    return new SourceOccurrenceDTO(
                            kind.name(), event.at(), actor instanceof Visible visible ? visible : null, event.body());
                })
                .toList();
        int omitted = events.isEmpty() ? 0 : Math.toIntExact(events.getFirst().total() - events.size());
        return Optional.of(new Read(work, row.body(), labels, row.head(), row.base(), history, omitted));
    }

    private static EntityNotFoundException unavailable() {
        return new EntityNotFoundException("This work is unavailable.");
    }
}
