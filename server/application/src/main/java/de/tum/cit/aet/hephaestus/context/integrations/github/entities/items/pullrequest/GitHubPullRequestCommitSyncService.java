package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.StartedReviews;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHGitActor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Stores and links the commits that GitHub lists for a pull request. The clone holds only what a branch or a tag reaches,
 * and a commit names its pull requests only while they are open or merged, so neither gives the commits of a closed pull
 * request or of a deleted branch.
 *
 * <p>A commit that is not stored yet is stored as a push stores it, without its text. {@code CommitMetadataEnrichmentService}
 * runs later in the same sync and brings its text. {@code CommitIdentityResolutionJob} links its people.
 *
 * <p>GitHub is asked with no transaction open. Each pull request is stored in its own transaction.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class GitHubPullRequestCommitSyncService {
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    static final int PULL_REQUESTS_PER_CALL = 20;

    /** So many failed calls one after the other end the run. */
    private static final int MAX_FAILED_CALLS = 3;

    /** GitHub counts every commit of a pull request, but it lists at most this many. */
    static final int LONGEST_LIST = 250;

    private static final String FIRST_PAGE = "";

    private static final String COMMITS_FRAGMENT = """
        fragment PullRequestCommits on PullRequestCommitConnection {
          totalCount
          pageInfo { hasNextPage endCursor }
          nodes {
            commit {
              oid
              url
              authoredDate
              committedDate
              author { email user { databaseId } }
              committer { email user { databaseId } }
            }
          }
        }
        """;

    private final PullRequestRepository pullRequests;
    private final CommitRepository commits;
    private final ProviderUserRepository users;
    private final ErasedCommitActors erasedActors;
    private final GitHubGraphQlClientProvider clients;
    private final SourceWrites sourceWrites;
    private final GitHubSyncProperties syncProperties;
    private final SyncSchedulerProperties schedulerProperties;
    private final StartedReviews reviews;

    /** The commits that GitHub listed so far for one head and target, by their SHA. */
    private record Listed(String head, String base, int total, SortedMap<String, GHCommit> commits) {
        /** A list that is not empty holds the head. */
        private boolean whole() {
            return commits.size() == total && (commits.isEmpty() || commits.containsKey(head));
        }
    }

    /**
     * The pull requests whose commits GitHub is asked for: those that changed since {@code changedSince}, and those for
     * which an event started a review in this workspace. The others stay out, because each list brings the names and
     * addresses of more people.
     */
    List<Integer> unread(long workspaceId, long repositoryId, Instant changedSince) {
        var unchanged = pullRequests.findUnchangedItemsWithUnreadCommits(workspaceId, repositoryId, changedSince);
        var reviewed = reviews.startedByEvent(workspaceId, unchanged);
        return pullRequests.findNumbersWithUnreadCommits(
                workspaceId, repositoryId, changedSince, reviewed.toArray(Long[]::new));
    }

    /**
     * Reads the commits of each pull request that {@link #unread} names. A
     * critical rate limit and {@link #MAX_FAILED_CALLS} end the run. If a call fails, its pull requests are asked next, one
     * by one, so one that GitHub cannot answer does not keep the others out.
     *
     * @param lastSyncedAt when the sync last read every changed pull request, or null before the first time
     */
    public void readCommits(Long scopeId, Repository repository, @Nullable Instant lastSyncedAt) {
        RepositoryOwnerAndName name =
                GitHubRepositoryNameParser.parse(repository.getNameWithOwner()).orElse(null);
        if (name == null) return;
        Instant changedSince = Instant.now().minus(Duration.ofDays(schedulerProperties.timeframeDays()));
        if (lastSyncedAt != null) {
            Instant window = lastSyncedAt.minus(syncProperties.incrementalSyncBuffer());
            if (window.isBefore(changedSince)) changedSince = window;
        }
        List<Integer> numbers = unread(scopeId, repository.getId(), changedSince);
        if (numbers.isEmpty()) return;

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        var calls = new ArrayDeque<List<Integer>>();
        for (int from = 0; from < numbers.size(); from += PULL_REQUESTS_PER_CALL)
            calls.add(numbers.subList(from, Math.min(from + PULL_REQUESTS_PER_CALL, numbers.size())));
        int whole = 0;
        int failedInARow = 0;
        while (!calls.isEmpty() && failedInARow < MAX_FAILED_CALLS && !clients.isRateLimitCritical(scopeId)) {
            List<Integer> asked = calls.remove();
            try {
                whole += read(scopeId, sourceWrites.renewed(grant), name, repository, asked);
                failedInARow = 0;
            } catch (RuntimeException e) {
                rethrowIfStopped(e);
                failedInARow++;
                log.warn(
                        "Failed to read the commits of pull requests: repoName={}, prCount={}, error={}",
                        sanitizeForLog(repository.getNameWithOwner()),
                        asked.size(),
                        e.getClass().getSimpleName());
                if (asked.size() > 1) asked.forEach(number -> calls.addFirst(List.of(number)));
            }
        }
        log.info(
                "Read the commits of pull requests: repoName={}, chosen={}, whole={}, callsLeft={}",
                sanitizeForLog(repository.getNameWithOwner()),
                numbers.size(),
                whole,
                calls.size());
    }

    /** Reads the lists of {@code numbers} page by page and stores each one at its end. Returns how many were whole. */
    private int read(
            Long scopeId,
            SourceGrant grant,
            RepositoryOwnerAndName name,
            Repository repository,
            List<Integer> numbers) {
        HttpGraphQlClient client = clients.forScope(scopeId, TIMEOUT);
        int whole = 0;
        Map<Integer, Listed> lists = new HashMap<>();
        Map<Integer, String> cursors = new LinkedHashMap<>();
        numbers.forEach(number -> cursors.put(number, FIRST_PAGE));
        while (!cursors.isEmpty()) {
            ClientGraphQlResponse response = ScmGraphQlRead.execute(client.document(query(cursors))
                    .variable("owner", name.owner())
                    .variable("name", name.name()));
            // An error can empty the account of a person, who would then look like somebody without one.
            String refusal = response == null ? "no response" : ScmGraphQlRead.refusal(response);
            if (response == null || refusal != null) throw new IllegalStateException(refusal);
            for (int number : List.copyOf(cursors.keySet())) {
                cursors.remove(number);
                try {
                    String next = addPage(response, number, lists);
                    Listed list = lists.get(number);
                    if (next != null) cursors.put(number, next);
                    else if (list != null && store(grant, repository, number, list)) whole++;
                } catch (ConnectionEndedException | SyncRunLostException e) {
                    throw e;
                } catch (RuntimeException e) {
                    log.warn(
                            "Failed to store the commits of a pull request, a later sync can choose it again: repoName={}, prNumber={}, error={}",
                            sanitizeForLog(repository.getNameWithOwner()),
                            number,
                            e.getClass().getSimpleName());
                }
            }
        }
        return whole;
    }

    /**
     * Adds the page that {@code response} holds for the pull request to its list, and returns the cursor of the next
     * page, or null after the last one. A list that cannot be read to its end is taken out of {@code lists}.
     */
    private static @Nullable String addPage(ClientGraphQlResponse response, int number, Map<Integer, Listed> lists) {
        Listed before = lists.remove(number);
        var field = response.field("repository." + alias(number));
        GHPullRequest answer = field.getValue() == null ? null : field.toEntity(GHPullRequest.class);
        var page = answer == null ? null : answer.getCommits();
        if (answer == null || page == null || answer.getHeadRefOid() == null || answer.getBaseRefName() == null)
            return null;
        Listed list = before == null
                ? new Listed(answer.getHeadRefOid(), answer.getBaseRefName(), page.getTotalCount(), new TreeMap<>())
                : before;
        // A push or a new target between two pages gives pages of two lists.
        if (!list.head().equals(answer.getHeadRefOid())
                || !list.base().equals(answer.getBaseRefName())
                || list.total() != page.getTotalCount()) return null;
        lists.put(number, list);
        if (page.getNodes() != null)
            for (GHPullRequestCommit node : page.getNodes())
                if (node != null && node.getCommit() != null)
                    list.commits().put(node.getCommit().getOid(), node.getCommit());
        // Its first page can still name an erased person.
        if (list.total() > LONGEST_LIST) return null;
        var info = page.getPageInfo();
        return info != null && Boolean.TRUE.equals(info.getHasNextPage()) ? info.getEndCursor() : null;
    }

    /**
     * Stores a list that was read to its end, if the pull request still has the head and the target that it was read for.
     * The people are held first, then the row of the pull request is locked, as each sync of a pull request does. New
     * commits follow in the order of their SHA, then the stored ones that name an erased person in the order of their ids.
     * Returns whether the list was whole.
     *
     * <p>If GitHub names an erased person, their emails first leave every commit of the provider, also one that is
     * already stored. That needs its own transactions, so the list is then stored in a second attempt. A stop in between
     * leaves the list unread.
     */
    private boolean store(SourceGrant grant, Repository repository, int number, Listed list) {
        if (!list.whole() && list.total() <= LONGEST_LIST) return false;
        var removed = new HashSet<Long>();
        var left = new HashSet<Long>();
        while (true) {
            boolean whole = storeUnlessErasedAreLeft(grant, repository, number, list, removed, left);
            if (left.isEmpty()) return whole;
            removeEmails(repository, list, left);
            removed.addAll(left);
        }
    }

    /** Stores nothing if {@code left} is not empty at the end: it holds the erased people that are not {@code removed}. */
    private boolean storeUnlessErasedAreLeft(
            SourceGrant grant, Repository repository, int number, Listed list, Set<Long> removed, Set<Long> left) {
        // A push stores its commits in another order, so the two can block each other.
        return sourceWrites.writeWithRetry(grant, () -> {
            Set<Long> erased = erasedActors.holdAndFindErased(repository.getServerId(), accounts(list));
            left.clear();
            left.addAll(erased);
            left.removeAll(removed);
            if (!left.isEmpty()) return false;
            PullRequest pullRequest = pullRequests
                    .findForUpdateByRepositoryIdAndNumber(repository.getId(), number)
                    .orElse(null);
            if (pullRequest == null
                    || pullRequest.getDeletedAt() != null
                    || !list.head().equals(pullRequest.getHeadRefOid())
                    || !list.base().equals(pullRequest.getBaseRefName())) return false;
            if (list.total() > LONGEST_LIST) {
                removeErased(repository, list, erased);
                pullRequest.setCommitsUnlistedHead(list.head());
                return false;
            }
            list.commits().values().forEach(commit -> storeIfMissing(repository, commit));
            removeErased(repository, list, erased);
            pullRequests.linkCommits(pullRequest.getId(), list.commits().keySet());
            pullRequest.setCommitsReadHead(list.head());
            return true;
        });
    }

    private void removeEmails(Repository repository, Listed list, Set<Long> erased) {
        list.commits().values().stream()
                .flatMap(commit -> Stream.of(commit.getAuthor(), commit.getCommitter()))
                .filter(actor -> account(actor).filter(erased::contains).isPresent())
                .map(GHGitActor::getEmail)
                .filter(Objects::nonNull)
                .distinct()
                .forEach(email -> erasedActors.removeEmailAtProvider(repository.getServerId(), email));
    }

    private Set<Long> accounts(Listed list) {
        return list.commits().values().stream()
                .flatMap(commit -> Stream.of(account(commit.getAuthor()), account(commit.getCommitter())))
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
    }

    /** Stores a commit that no other way brought. */
    private void storeIfMissing(Repository repository, GHCommit commit) {
        long repositoryId = repository.getId();
        if (!commits.existsByShaAndRepositoryId(commit.getOid(), repositoryId))
            new CommitObservation(
                            repositoryId,
                            commit.getOid(),
                            null,
                            null,
                            CommitDetailsPersister.fit(commit.getUrl().toString(), Commit.HTML_URL_LENGTH),
                            instant(commit.getAuthoredDate()),
                            instant(commit.getCommittedDate()),
                            actor(repository, commit.getAuthor()),
                            actor(repository, commit.getCommitter()))
                    .storePush(commits, true, null);
    }

    /**
     * Removes the erased people from the listed commits that are stored. A commit that was stored before can hold them too: a capture can
     * have stored it after {@link #removeEmails}.
     */
    private void removeErased(Repository repository, Listed list, Set<Long> erased) {
        var found = new TreeMap<Long, GHCommit>();
        for (GHCommit commit : list.commits().values())
            if (isErased(repository, commit.getAuthor(), erased) || isErased(repository, commit.getCommitter(), erased))
                commits.findByShaAndRepositoryId(commit.getOid(), repository.getId())
                        .ifPresent(stored -> found.put(stored.getId(), commit));
        erasedActors.lockForRemoval(List.copyOf(found.keySet()));
        found.forEach((id, commit) -> erasedActors.remove(
                id,
                isErased(repository, commit.getAuthor(), erased),
                false,
                isErased(repository, commit.getCommitter(), erased)));
    }

    /**
     * The actor with the stored user whom GitHub names, so the choice of a known person holds from the start. The
     * commit identity job links the others.
     */
    private CommitObservation.Actor actor(Repository repository, @Nullable GHGitActor actor) {
        Long account = nativeId(actor);
        Long userId = account == null
                ? null
                : users.findIdByNativeIdAndServerId(account, repository.getServerId())
                        .orElse(null);
        String email = actor == null ? null : actor.getEmail();
        return new CommitObservation.Actor(
                userId, email == null ? null : CommitDetailsPersister.fit(email, Commit.EMAIL_LENGTH));
    }

    private boolean isErased(Repository repository, @Nullable GHGitActor actor, Set<Long> erased) {
        Optional<Long> account = account(actor);
        if (account.isPresent()) return erased.contains(account.get());
        // An answer with an error is refused, so a missing user means that no account owns the email.
        return actor != null
                && actor.getEmail() != null
                && erasedActors.erasedAddress(repository.getServerId(), actor.getEmail());
    }

    private Optional<Long> account(@Nullable GHGitActor actor) {
        return Optional.ofNullable(erasedActors.subject(nativeId(actor), actor == null ? null : actor.getEmail()));
    }

    private static @Nullable Long nativeId(@Nullable GHGitActor actor) {
        Integer id = actor == null || actor.getUser() == null
                ? null
                : actor.getUser().getDatabaseId();
        return id == null ? null : id.longValue();
    }

    private static @Nullable Instant instant(@Nullable OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    private static String alias(int number) {
        return "pr" + number;
    }

    /** One alias for each pull request, because no GraphQL variable can stand in for an alias. */
    static String query(Map<Integer, String> cursors) {
        var query = new StringBuilder("""
            query($owner: String!, $name: String!) {
              rateLimit { cost limit remaining resetAt }
              repository(owner: $owner, name: $name) {
            """);
        cursors.forEach((number, cursor) -> query.append("    ")
                .append(alias(number))
                .append(": pullRequest(number: ")
                .append(number)
                .append(") { headRefOid baseRefName commits(first: 100")
                .append(cursor.equals(FIRST_PAGE) ? "" : ", after: \"" + cursor + "\"")
                .append(") { ...PullRequestCommits } }\n"));
        return query.append("  }\n}\n").append(COMMITS_FRAGMENT).toString();
    }
}
