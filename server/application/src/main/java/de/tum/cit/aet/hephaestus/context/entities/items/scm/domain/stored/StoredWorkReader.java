package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stored work of every source-control tool. The rows of all tools have ids of one sequence. A read that answers with
 * people and labels runs in a transaction, because their lists load only then.
 */
@Component
@RequiredArgsConstructor
public class StoredWorkReader {
    private final List<ToolStoredWork> tools;
    private final List<ToolStoredDiscussions> discussions;
    private final List<ToolStoredRepositories> repositories;
    private final List<ToolStoredSources> sources;

    public Optional<StoredRevision> revision(long id) {
        return one(tools, tool -> tool.revision(id));
    }

    @Transactional(readOnly = true)
    public Optional<StoredIssue> issue(long id) {
        return one(tools, tool -> tool.issue(id));
    }

    @Transactional(readOnly = true)
    public Optional<StoredChange> change(long id) {
        return one(tools, tool -> tool.change(id));
    }

    @Transactional(readOnly = true)
    public Optional<HeadCheckRuns> checks(long changeId) {
        return one(tools, tool -> tool.checks(changeId));
    }

    @Transactional(readOnly = true)
    public List<StoredIssue> closedBy(ItemRef change) {
        return all(tools, tool -> tool.closedBy(change));
    }

    @Transactional(readOnly = true)
    public List<StoredIssue> issues(long repositoryId, Collection<Integer> numbers) {
        return numbers.isEmpty() ? List.of() : all(tools, tool -> tool.issues(repositoryId, numbers));
    }

    public Map<Integer, Long> changesNumbered(long repositoryId, Collection<Integer> numbers) {
        if (numbers.isEmpty()) return Map.of();
        return tools.stream()
                .flatMap(tool -> tool.changesNumbered(repositoryId, numbers).entrySet().stream())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public Optional<StoredRepository> repository(long id) {
        return repositories(List.of(id)).stream().findFirst();
    }

    public List<StoredRepository> repositories(Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : all(repositories, tool -> tool.repositories(ids));
    }

    public Optional<Long> repositoryId(long serverId, long nativeId) {
        return one(repositories, tool -> tool.repositoryId(serverId, nativeId));
    }

    /** As {@link ToolStoredRepositories#claimForIndex}. A repository that no tool stores any more refuses the caller. */
    public void claimForIndex(long repositoryId) {
        if (repositories.stream().noneMatch(tool -> tool.claimForIndex(repositoryId))) {
            throw new ObjectOptimisticLockingFailureException(StoredRepository.class, repositoryId);
        }
    }

    /** As {@link ToolStoredRepositories#claimReaders}. */
    public List<ToolStoredRepositories.Reader> claimReaders(StoredRepository repository, long workspaceId) {
        return all(repositories, tool -> tool.claimReaders(repository, workspaceId));
    }

    /** As {@link ToolStoredRepositories#monitors}. */
    public boolean monitors(long workspaceId, long connectionId, long repositoryId, boolean available) {
        return repositories.stream()
                .anyMatch(tool -> tool.monitors(workspaceId, connectionId, repositoryId, available));
    }

    public List<ToolStoredRepositories.Monitored> monitored(long workspaceId) {
        return all(repositories, tool -> tool.monitored(workspaceId));
    }

    public List<StoredSource> sources(Collection<Long> ids) {
        return ids.isEmpty() ? List.of() : all(sources, tool -> tool.sources(ids));
    }

    public Optional<Long> numbered(long repositoryId, ItemKind kind, int number) {
        return one(sources, tool -> tool.numbered(repositoryId, kind, number));
    }

    public List<Long> live(long repositoryId, ItemKind kind) {
        return all(sources, tool -> tool.live(repositoryId, kind));
    }

    public Optional<StoredDiscussion> discussion(long workId) {
        return one(discussions, tool -> tool.state(workId));
    }

    public List<StoredMessage> messages(long workId) {
        return all(discussions, tool -> tool.messages(workId));
    }

    public List<StoredLineComment> lineComments(long changeId, int limit) {
        return all(discussions, tool -> tool.lineComments(changeId, limit));
    }

    public List<StoredThread> threads(long changeId) {
        return all(discussions, tool -> tool.threads(changeId));
    }

    /** An absent result means that the connection cannot read the repository, even if the change has no reviews. */
    public Optional<List<StoredReview>> reviewsOf(long workspaceId, long connectionId, StoredChange change) {
        if (!monitors(workspaceId, connectionId, change.work().repository().id(), false)) return Optional.empty();
        return Optional.of(reviewsOf(change.work().id()));
    }

    public List<StoredReview> reviewsOf(long changeId) {
        return all(discussions, tool -> tool.reviewsOf(changeId));
    }

    public Set<DiscussionEntries.Entry> present(long workspaceId, long workId, Set<DiscussionEntries.Entry> entries) {
        if (entries.isEmpty()) return Set.of();
        return discussions.stream()
                .flatMap(tool -> tool.present(workspaceId, workId, entries).stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static <T, A> Optional<A> one(List<T> tools, Function<T, Optional<A>> read) {
        return tools.stream().flatMap(tool -> read.apply(tool).stream()).findFirst();
    }

    private static <T, A> List<A> all(List<T> tools, Function<T, List<A>> read) {
        return tools.stream().flatMap(tool -> read.apply(tool).stream()).toList();
    }
}
