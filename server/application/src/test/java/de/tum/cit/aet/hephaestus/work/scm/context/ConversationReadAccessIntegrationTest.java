package de.tum.cit.aet.hephaestus.work.scm.context;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.UserContentSource;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.WorkspaceContentSource;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Which repositories the conversation documents name work from, on GitHub and GitLab. Other people's work needs proof
 * that the developer may read the repository; their own work needs no confirmation.
 */
class ConversationReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Duration EXPIRED = Duration.ofDays(3);

    @Autowired
    private WorkspaceContentSource workspaceContext;

    @Autowired
    private UserContentSource userContext;

    @Autowired
    private ActivityContentSource activity;

    @Autowired
    private RecentAuthoredWorkContentSource recentAuthoredWork;

    @Autowired
    private MergeReadinessContentSource mergeReadiness;

    @Autowired
    private IssueDetailSource issueDetail;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private IssueCommentRepository comments;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private PullRequestReviewCommentRepository inlineComments;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    private final AtomicLong nativeIds = new AtomicLong(260_000);
    private final Instant yesterday = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);

    private IdentityProvider provider = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private User developer = new User();
    private User teammate = new User();

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameOtherPeoplesWorkOnlyWhereTheDeveloperIsConfirmedToRead(IdentityProviderType type) {
        connect(type);
        Map<String, Repository> all = everyProof();
        Map<String, Issue> assigned = new HashMap<>();
        all.forEach((name, repository) -> {
            assigned.put(name, assignedIssue(repository));
            PullRequest asking = pullRequest(repository, teammate);
            Map<User, RequestedReviewer.@Nullable ReviewState> reviewers = new HashMap<>();
            reviewers.put(developer, null);
            asking.replaceRequestedReviewers(reviewers, yesterday);
            pullRequests.save(asking);
            reviewed(pullRequest(repository, teammate), developer);
        });
        Issue readable = in(assigned, "team/listed");
        readable.setParentIssue(in(assigned, "team/ended"));
        issues.save(readable);

        JsonNode waiting = workspaceContext.buildPayload(workspace.getId(), accountId(developer));
        JsonNode counts = userContext.buildPayload(workspace.getId(), accountId(developer));
        JsonNode done = activity.buildPayload(workspace.getId(), accountId(developer));

        assertThat(named(waiting.path("assignedIssues"))).containsExactlyInAnyOrder("team/public", "team/listed");
        assertThat(named(waiting.path("pendingReviewRequests")))
                .containsExactlyInAnyOrder("team/public", "team/listed");
        assertThat(waiting.path("coverage").asString()).contains("does not prove that nothing exists");
        assertThat(counts.at("/openWork/openPullRequestsAwaitingYourReview").asInt())
                .isEqualTo(2);
        assertThat(counts.at("/recentPeriod/reviewsByYou").asInt()).isEqualTo(2);
        assertThat(done.path("reviewsGiven")
                        .valueStream()
                        .map(review ->
                                review.path("pullRequest").path("repository").asString()))
                .containsExactlyInAnyOrder("team/public", "team/listed");
        JsonNode detail = issueDetail.inspect(workspace.getId(), accountId(developer), readable.getId());
        assertThat(detail.path("issue").path("number").asInt()).isEqualTo(readable.getNumber());
        assertThat(detail.path("issue").has("parentIssue"))
                .as("related work in a repository the developer may not read")
                .isFalse();
        for (String name : List.of("team/ended", "team/unlisted", "team/expired")) {
            assertThat(issueDetail
                            .inspect(
                                    workspace.getId(),
                                    accountId(developer),
                                    in(assigned, name).getId())
                            .path("status")
                            .asString())
                    .as(name)
                    .isEqualTo("NOT_FOUND");
        }
    }

    /** Nothing in the stored copy proves that access ended, so a repository without a confirmation keeps own work. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldUseTheProjectFeaturesForTheDevelopersOwnGitLabWork(IdentityProviderType type) {
        connect(type);
        Map<String, Repository> all = everyProof();
        all.values().forEach(repository -> {
            PullRequest own = pullRequest(repository, developer);
            if (type == IdentityProviderType.GITLAB) reviewed(own, teammate);
            PullRequest other = pullRequest(repository, teammate);
            Stream.of(own, other).forEach(work -> {
                commented(work);
                commentedInline(work);
            });
            Issue issue = issue(repository, developer);
            issue.addAssignee(developer);
            issues.save(issue);
        });

        var visible = type == IdentityProviderType.GITLAB ? Set.of("team/public", "team/listed") : all.keySet();
        assertThat(ownWork()).allSatisfy(names -> assertThat(names).containsExactlyInAnyOrderElementsOf(visible));
        JsonNode counts = userContext.buildPayload(workspace.getId(), accountId(developer));
        assertThat(counts.at("/openWork/openAuthoredPullRequests").asInt()).isEqualTo(visible.size());
        assertThat(counts.at("/openWork/openAuthoredIssues").asInt()).isEqualTo(visible.size());
        assertThat(counts.at("/recentPeriod/reviewsOnYourPullRequests").asInt()).isEqualTo(visible.size());
        assertThat(named(workspaceContext
                        .buildPayload(workspace.getId(), accountId(developer))
                        .path("assignedIssues")))
                .as("assigned issues that the developer wrote")
                .containsExactlyInAnyOrderElementsOf(visible);
        List<String> commentedOn = new ArrayList<>(visible);
        commentedOn.addAll(List.of("team/public", "team/listed"));
        JsonNode done = activity.buildPayload(workspace.getId(), accountId(developer));
        Map.of("comments", "on", "inlineComments", "pullRequest")
                .forEach((list, work) -> assertThat(done.path(list)
                                .valueStream()
                                .map(comment ->
                                        comment.path(work).path("repository").asString()))
                        .as("%s with access to the project feature", list)
                        .containsExactlyInAnyOrderElementsOf(commentedOn));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveOutSomeoneElsesClosingIssueWhereTheRepositoryIsNotConfirmed(IdentityProviderType type) {
        connect(type);
        everyProof().forEach((name, repository) -> {
            PullRequest own = pullRequest(repository, developer);
            Issue written = issue(repository, developer);
            Issue other = issue(repository, teammate);
            own.getClosingIssues().addAll(List.of(written, other));
            pullRequests.save(own);

            JsonNode entry = mergeReadiness
                    .inspect(workspace.getId(), accountId(developer), own.getId())
                    .path("pullRequests")
                    .path(0);

            boolean confirmed = List.of("team/public", "team/listed").contains(name);
            if (type == IdentityProviderType.GITLAB && !confirmed) {
                assertThat(entry.isMissingNode()).as(name).isTrue();
                return;
            }
            assertThat(entry.path("closingIssues")
                            .valueStream()
                            .map(issue -> issue.path("number").asInt()))
                    .as(name)
                    .containsExactlyElementsOf(
                            confirmed ? List.of(written.getNumber(), other.getNumber()) : List.of(written.getNumber()));
            assertThat(entry.path("closingIssuesStatus").asString())
                    .as(name)
                    .isEqualTo(confirmed ? "COMPLETE" : "UNKNOWN");
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveOutSomeoneElsesRelatedWorkWhereTheRepositoryIsNotConfirmed(IdentityProviderType type) {
        connect(type);
        Map<String, Repository> all = everyProof();
        all.forEach((name, repository) -> {
            boolean confirmed = List.of("team/public", "team/listed").contains(name);
            for (boolean own : List.of(true, false)) {
                User author = own ? developer : teammate;
                Issue issue = issue(in(all, "team/listed"), developer);
                Issue parent = issue(repository, author);
                Issue child = issue(repository, author);
                Issue blocker = issue(repository, author);
                Issue blocked = issue(repository, author);
                PullRequest closing = pullRequest(repository, author);
                issue.setParentIssue(parent);
                issue.getBlockedBy().add(blocker);
                issues.save(issue);
                child.setParentIssue(issue);
                issues.save(child);
                blocked.getBlockedBy().add(issue);
                issues.save(blocked);
                closing.getClosingIssues().add(issue);
                pullRequests.save(closing);

                JsonNode detail = issueDetail
                        .inspect(workspace.getId(), accountId(developer), issue.getId())
                        .path("issue");

                boolean shown = confirmed || (own && type == IdentityProviderType.GITHUB);
                String which = name + " by " + author.getLogin();
                assertThat(detail.path("parentIssue").path("number").asInt())
                        .as("parent in %s", which)
                        .isEqualTo(shown ? parent.getNumber() : 0);
                Map.of(
                                "/subIssues/items", child,
                                "/blockedBy", blocker,
                                "/blocking", blocked,
                                "/closingPullRequests", closing)
                        .forEach((list, related) -> assertThat(detail.at(list)
                                        .valueStream()
                                        .map(entry -> entry.path("number").asInt()))
                                .as("%s in %s", list, which)
                                .containsExactlyElementsOf(shown ? List.of(related.getNumber()) : List.of()));
            }
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameNothingInAWorkspaceThatDoesNotMonitorTheRepository(IdentityProviderType type) {
        connect(type);
        Repository repository = monitored("team/listed", Repository.Visibility.PRIVATE);
        listed(repository, Duration.ZERO, developer, Permission.WRITE);
        assignedIssue(repository);
        pullRequest(repository, developer);
        Workspace other = createWorkspace("other-team", "Other team", "other-team", AccountType.ORG, developer);
        connectActivitySource(other, provider);

        JsonNode waiting = workspaceContext.buildPayload(other.getId(), accountId(developer));

        assertThat(waiting.path("status").isMissingNode()).isTrue();
        assertThat(waiting.path("assignedIssues")).isEmpty();
        assertThat(recentAuthoredWork
                        .buildPayload(other.getId(), accountId(developer))
                        .path("pullRequests"))
                .isEmpty();
    }

    private void connect(IdentityProviderType type) {
        provider = type == IdentityProviderType.GITLAB ? ensureGitLabProvider() : ensureGitHubProvider();
        developer = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "developer", provider));
        teammate = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "teammate", provider));
        workspace = createWorkspace("readers-team", "Readers team", "readers-team", AccountType.ORG, developer);
        connectActivitySource(workspace, provider);
    }

    /** One monitored repository for each thing the stored copy can prove about the developer, by name. */
    private Map<String, Repository> everyProof() {
        Repository open = monitored("team/public", Repository.Visibility.PUBLIC);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = now(),"
                        + " public_observation_at = now(), " + WITH_CURRENT_ACCESS + " WHERE native_id = ?",
                open.getNativeId());
        boolean gitLab = provider.getType() == IdentityProviderType.GITLAB;
        Repository listed = monitored("team/listed", Repository.Visibility.PRIVATE);
        // Reporter is the lowest GitLab role that reads code, and read the lowest on GitHub.
        listed(listed, Duration.ZERO, developer, gitLab ? Permission.TRIAGE : Permission.READ);
        Repository ended = monitored("team/ended", Repository.Visibility.PRIVATE);
        if (gitLab) listed(ended, Duration.ZERO, developer, Permission.READ);
        else listed(ended, Duration.ZERO, teammate, Permission.WRITE);
        Repository unlisted = monitored("team/unlisted", Repository.Visibility.PRIVATE);
        listed(unlisted, Duration.ZERO, developer, Permission.WRITE);
        WorkspaceTestFixtures.stoppedListing(jdbc, unlisted.getId());
        Repository expired = monitored("team/expired", Repository.Visibility.PRIVATE);
        listed(expired, EXPIRED, teammate, Permission.WRITE);
        return Stream.of(open, listed, ended, unlisted, expired)
                .collect(HashMap::new, (map, one) -> map.put(one.getNameWithOwner(), one), Map::putAll);
    }

    private static <T> T in(Map<String, T> work, String repository) {
        return Objects.requireNonNull(work.get(repository), repository);
    }

    private void listed(Repository repository, Duration age, User reader, Permission role) {
        WorkspaceTestFixtures.completeListing(jdbc, repository.getId(), age, Map.of(reader.getId(), role));
    }

    @Test
    void shouldKeepMergeRequestsWhenIssuesAreDisabledAndOmitReadinessWithoutFiles() {
        connect(IdentityProviderType.GITLAB);
        var repo = in(everyProof(), "team/public");
        pullRequest(repo, developer);
        issue(repo, developer);
        jdbc.update("UPDATE repository SET issues_access = 'DISABLED' WHERE id = ?", repo.getId());
        var counts = userContext.buildPayload(workspace.getId(), accountId(developer));
        assertThat(counts.at("/openWork/openAuthoredPullRequests").asInt()).isOne();
        assertThat(counts.at("/openWork/openAuthoredIssues").asInt(-1)).isZero();
        jdbc.update("UPDATE repository SET repository_access = 'DISABLED' WHERE id = ?", repo.getId());
        assertThat(ownWork()).containsExactly(List.of("team/public"), List.of("team/public"), List.of());
    }

    /** The repositories of the developer's own pull requests, in each document that lists them. */
    private List<List<String>> ownWork() {
        List<ObjectNode> documents = Objects.requireNonNull(transaction.execute(_ -> List.of(
                recentAuthoredWork.buildPayload(workspace.getId(), accountId(developer)),
                activity.buildPayload(workspace.getId(), accountId(developer)),
                mergeReadiness.buildPayload(workspace.getId(), accountId(developer)))));
        return documents.stream()
                .map(payload -> Stream.of("pullRequests", "notLoaded")
                        .flatMap(list -> named(payload.path(list)).stream())
                        .toList())
                .toList();
    }

    /** The repository of each entry, from its name or else its link. */
    private List<String> named(JsonNode list) {
        return list.valueStream()
                .map(entry -> entry.path("repository")
                        .asString(entry.path("url")
                                .asString()
                                .replace(provider.getServerUrl() + "/", "")
                                .replaceAll("/(-/merge_requests|pull)/.*", "")))
                .toList();
    }

    private Repository monitored(String path, Repository.Visibility visibility) {
        Repository repository = new Repository();
        repository.setNativeId(nativeIds.incrementAndGet());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName(path.substring(path.indexOf('/') + 1));
        repository.setNameWithOwner(path);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + path);
        repository.setVisibility(visibility);
        repository.setPrivate(visibility != Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(yesterday);
        repository.setUpdatedAt(yesterday);
        Repository saved = repositories.saveAndFlush(repository);
        if (provider.getType() == IdentityProviderType.GITLAB)
            WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, saved.getId());
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(workspace, path, saved.getNativeId()));
        return saved;
    }

    private Issue assignedIssue(Repository repository) {
        Issue issue = issue(repository, teammate);
        issue.addAssignee(developer);
        return issues.save(issue);
    }

    private Issue issue(Repository repository, User author) {
        Issue issue = new Issue();
        fill(issue, repository, author, "/issues/");
        return issues.save(issue);
    }

    private void commented(PullRequest pullRequest) {
        IssueComment comment = new IssueComment();
        comment.setNativeId(nativeIds.incrementAndGet());
        comment.setProviderId(Objects.requireNonNull(provider.getId()));
        comment.setIssue(pullRequest);
        comment.setAuthor(developer);
        comment.setBody("A reply.");
        comment.setHtmlUrl(pullRequest.getHtmlUrl() + "#comment");
        comment.setAuthorAssociation(AuthorAssociation.MEMBER);
        comment.setCreatedAt(yesterday);
        comments.save(comment);
    }

    private void commentedInline(PullRequest pullRequest) {
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(nativeIds.incrementAndGet());
        thread.setProviderId(Objects.requireNonNull(provider.getId()));
        thread.setPullRequest(pullRequest);
        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
        thread.setPath("src/Main.java");
        thread.setLine(12);
        thread.setCreatedAt(yesterday);
        PullRequestReviewComment comment = new PullRequestReviewComment();
        comment.setNativeId(nativeIds.incrementAndGet());
        comment.setProviderId(Objects.requireNonNull(provider.getId()));
        comment.setPullRequest(pullRequest);
        comment.setThread(threads.save(thread));
        if (provider.getType() == IdentityProviderType.GITHUB) comment.setReview(reviewed(pullRequest, developer));
        comment.setAuthor(developer);
        comment.setBody("An inline reply.");
        comment.setPath("src/Main.java");
        comment.setLine(12);
        comment.setCommitId("a".repeat(40));
        comment.setOriginalCommitId("a".repeat(40));
        comment.setHtmlUrl(pullRequest.getHtmlUrl() + "#inline");
        comment.setCreatedAt(yesterday);
        inlineComments.save(comment);
    }

    private PullRequest pullRequest(Repository repository, User author) {
        PullRequest pullRequest = new PullRequest();
        fill(
                pullRequest,
                repository,
                author,
                provider.getType() == IdentityProviderType.GITLAB ? "/-/merge_requests/" : "/pull/");
        return pullRequests.save(pullRequest);
    }

    private void fill(Issue work, Repository repository, User author, String path) {
        long nativeId = nativeIds.incrementAndGet();
        work.setNativeId(nativeId);
        work.setProviderId(Objects.requireNonNull(provider.getId()));
        work.setRepository(repository);
        work.setNumber((int) (nativeId % 100_000));
        work.setTitle("Work in " + repository.getNameWithOwner());
        work.setState(Issue.State.OPEN);
        work.setHtmlUrl(repository.getHtmlUrl() + path + work.getNumber());
        work.setAuthor(author);
        work.setCreatedAt(yesterday);
        work.setUpdatedAt(yesterday);
    }

    private PullRequestReview reviewed(PullRequest pullRequest, User reviewer) {
        PullRequestReview review = new PullRequestReview();
        review.setNativeId(nativeIds.incrementAndGet());
        review.setProviderId(Objects.requireNonNull(provider.getId()));
        review.setPullRequest(pullRequest);
        review.setAuthor(reviewer);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setBody("A comment.");
        review.setHtmlUrl(pullRequest.getHtmlUrl() + "#review");
        review.setSubmittedAt(yesterday);
        return reviews.save(review);
    }
}
