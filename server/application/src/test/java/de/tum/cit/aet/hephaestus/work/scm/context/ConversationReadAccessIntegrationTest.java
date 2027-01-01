package de.tum.cit.aet.hephaestus.work.scm.context;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.withCurrentAccess;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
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
    private ActivityContentSource activity;

    @Autowired
    private RecentAuthoredWorkContentSource recentAuthoredWork;

    @Autowired
    private MergeReadinessContentSource mergeReadiness;

    @Autowired
    private IssueDetailSource issueDetail;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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
        Map<String, Place> all = everyProof();
        Map<String, Work> assigned = new HashMap<>();
        all.forEach((name, repository) -> {
            assigned.put(name, assignedIssue(repository));
            Work asking = change(repository, teammate);
            fixtureRows.update(
                    repository.gitHub()
                            ? "INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)"
                            : "INSERT INTO gitlab.reviewer (merge_request_id, user_id) VALUES (?, ?)",
                    asking.id(),
                    developer.getId());
            reviewed(change(repository, teammate), developer);
        });
        Work readable = in(assigned, "team/listed");
        parent(readable, in(assigned, "team/ended"));

        JsonNode done = activity.buildPayload(workspace.getId(), accountId(developer));

        assertThat(done.path("reviewsGiven")
                        .valueStream()
                        .map(review ->
                                review.path("pullRequest").path("repository").asString()))
                .containsExactlyInAnyOrder("team/public", "team/listed");
        JsonNode detail = issueDetail.inspect(workspace.getId(), accountId(developer), readable.id());
        assertThat(detail.path("issue").path("number").asInt()).isEqualTo(readable.number());
        assertThat(detail.path("issue").has("parentIssue"))
                .as("related work in a repository the developer may not read")
                .isFalse();
        for (String name : List.of("team/ended", "team/unlisted", "team/expired")) {
            assertThat(issueDetail
                            .inspect(
                                    workspace.getId(),
                                    accountId(developer),
                                    in(assigned, name).id())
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
        Map<String, Place> all = everyProof();
        all.values().forEach(repository -> {
            Work own = change(repository, developer);
            if (type == IdentityProviderType.GITLAB) reviewed(own, teammate);
            Work other = change(repository, teammate);
            Stream.of(own, other).forEach(work -> {
                commented(work);
                commentedInline(work);
            });
            assign(issue(repository, developer));
        });

        var visible = type == IdentityProviderType.GITLAB ? Set.of("team/public", "team/listed") : all.keySet();
        assertThat(ownWork()).allSatisfy(names -> assertThat(names).containsExactlyInAnyOrderElementsOf(visible));
        List<String> commentedOn = new ArrayList<>(visible);
        commentedOn.addAll(List.of("team/public", "team/listed"));
        // The Mentor reads this file inside the transaction of `contribute`.
        JsonNode done = Objects.requireNonNull(
                transaction.execute(_ -> activity.buildPayload(workspace.getId(), accountId(developer))));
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
            Work own = change(repository, developer);
            Work written = issue(repository, developer);
            Work other = issue(repository, teammate);
            closes(own, written);
            closes(own, other);

            JsonNode entry = mergeReadiness
                    .inspect(workspace.getId(), accountId(developer), own.id())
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
                            confirmed ? List.of(written.number(), other.number()) : List.of(written.number()));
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
        Map<String, Place> all = everyProof();
        all.forEach((name, repository) -> {
            boolean confirmed = List.of("team/public", "team/listed").contains(name);
            for (boolean own : List.of(true, false)) {
                User author = own ? developer : teammate;
                Work issue = issue(in(all, "team/listed"), developer);
                Work parent = issue(repository, author);
                Work child = issue(repository, author);
                Work blocker = issue(repository, author);
                Work blocked = issue(repository, author);
                Work closing = change(repository, author);
                parent(issue, parent);
                parent(child, issue);
                blocks(blocker, issue);
                blocks(issue, blocked);
                closes(closing, issue);

                JsonNode detail = issueDetail
                        .inspect(workspace.getId(), accountId(developer), issue.id())
                        .path("issue");

                boolean shown = confirmed || (own && type == IdentityProviderType.GITHUB);
                String which = name + " by " + author.getLogin();
                assertThat(detail.path("parentIssue").path("number").asInt())
                        .as("parent in %s", which)
                        .isEqualTo(shown ? parent.number() : 0);
                Map.of(
                                "/subIssues/items", child,
                                "/blockedBy", blocker,
                                "/blocking", blocked,
                                "/closingPullRequests", closing)
                        .forEach((list, related) -> assertThat(detail.at(list)
                                        .valueStream()
                                        .map(entry -> entry.path("number").asInt()))
                                .as("%s in %s", list, which)
                                .containsExactlyElementsOf(shown ? List.of(related.number()) : List.of()));
            }
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameNothingInAWorkspaceThatDoesNotMonitorTheRepository(IdentityProviderType type) {
        connect(type);
        Place repository = monitored("team/listed", "PRIVATE");
        listed(repository, Duration.ZERO, developer, GHRepositoryPermission.WRITE);
        assignedIssue(repository);
        change(repository, developer);
        Workspace other = createWorkspace("other-team", "Other team", "other-team", AccountType.ORG, developer);
        connectActivitySource(other, provider);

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
    private Map<String, Place> everyProof() {
        Place open = monitored("team/public", "PUBLIC");
        fixtureRows.update(
                "UPDATE " + open.connectedTable() + " SET repository_visibility_confirmed_at = now(),"
                        + " public_observation_at = now(), " + withCurrentAccess(open.connectedTable())
                        + " WHERE native_id = ?",
                open.nativeId());
        boolean gitLab = provider.getType() == IdentityProviderType.GITLAB;
        Place listed = monitored("team/listed", "PRIVATE");
        // Reporter is the lowest GitLab role that reads code, and read the lowest on GitHub.
        listed(listed, Duration.ZERO, developer, gitLab ? GHRepositoryPermission.TRIAGE : GHRepositoryPermission.READ);
        Place ended = monitored("team/ended", "PRIVATE");
        if (gitLab) listed(ended, Duration.ZERO, developer, GHRepositoryPermission.READ);
        else listed(ended, Duration.ZERO, teammate, GHRepositoryPermission.WRITE);
        Place unlisted = monitored("team/unlisted", "PRIVATE");
        listed(unlisted, Duration.ZERO, developer, GHRepositoryPermission.WRITE);
        WorkspaceTestFixtures.stoppedListing(jdbc, unlisted.id());
        Place expired = monitored("team/expired", "PRIVATE");
        listed(expired, EXPIRED, teammate, GHRepositoryPermission.WRITE);
        return Stream.of(open, listed, ended, unlisted, expired)
                .collect(HashMap::new, (map, one) -> map.put(one.path(), one), Map::putAll);
    }

    private static <T> T in(Map<String, T> work, String repository) {
        return Objects.requireNonNull(work.get(repository), repository);
    }

    private void listed(Place repository, Duration age, User reader, GHRepositoryPermission role) {
        WorkspaceTestFixtures.completeListing(jdbc, repository.id(), age, Map.of(reader.getId(), role));
    }

    @Test
    void shouldKeepMergeRequestsWhenIssuesAreDisabledAndOmitReadinessWithoutFiles() {
        connect(IdentityProviderType.GITLAB);
        var repo = in(everyProof(), "team/public");
        change(repo, developer);
        issue(repo, developer);
        fixtureRows.update("UPDATE gitlab.project SET issues_access = 'DISABLED' WHERE id = ?", repo.id());
        assertThat(ownWork()).containsExactly(List.of("team/public"), List.of("team/public"), List.of("team/public"));
        fixtureRows.update("UPDATE gitlab.project SET repository_access = 'DISABLED' WHERE id = ?", repo.id());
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

    private Place monitored(String path, String visibility) {
        Place place = StoredWorkFixtures.place(jdbc, provider, path, nativeIds.incrementAndGet(), visibility);
        if (!place.gitHub()) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        StoredWorkFixtures.connect(jdbc, workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), place);
        return place;
    }

    private Work assignedIssue(Place repository) {
        Work issue = issue(repository, teammate);
        assign(issue);
        return issue;
    }

    private void assign(Work issue) {
        fixtureRows.update(
                "INSERT INTO " + schema(issue) + ".issue_assignee (issue_id, user_id) VALUES (?, ?)",
                issue.id(),
                developer.getId());
    }

    private Work issue(Place repository, User author) {
        return work(repository, false, author);
    }

    /** A pull request or a merge request. */
    private Work change(Place repository, User author) {
        return work(repository, true, author);
    }

    private Work work(Place repository, boolean change, User author) {
        int number = (int) (nativeIds.incrementAndGet() % 100_000);
        Work work = StoredWorkFixtures.work(jdbc, repository, change, number, "Work in " + repository.path(), null);
        StoredWorkFixtures.change(
                jdbc,
                work,
                Map.of(
                        "author_id",
                        author.getId(),
                        "created_at",
                        Timestamp.from(yesterday),
                        "updated_at",
                        Timestamp.from(yesterday)));
        return work;
    }

    private void parent(Work child, Work parent) {
        StoredWorkFixtures.change(jdbc, child, Map.of("parent_issue_id", parent.id()));
    }

    private void blocks(Work blocker, Work blocked) {
        fixtureRows.update(
                "INSERT INTO " + schema(blocker)
                        + ".issue_blocking (blocked_issue_id, blocking_issue_id) VALUES (?, ?)",
                blocked.id(),
                blocker.id());
    }

    private void closes(Work change, Work issue) {
        fixtureRows.update(
                change.place().gitHub()
                        ? "INSERT INTO github.pull_request_closing_issue (pull_request_id, issue_id) VALUES (?, ?)"
                        : "INSERT INTO gitlab.merge_request_closing_issue (merge_request_id, issue_id) VALUES (?, ?)",
                change.id(),
                issue.id());
    }

    private static String schema(Work work) {
        return work.place().gitHub() ? "github" : "gitlab";
    }

    private void commented(Work change) {
        StoredWorkFixtures.message(jdbc, change, developer.getId(), "A reply.", yesterday);
    }

    private void commentedInline(Work change) {
        long providerId = Objects.requireNonNull(provider.getId());
        var at = Timestamp.from(yesterday);
        if (!change.place().gitHub()) {
            long discussion = inserted("""
                    INSERT INTO gitlab.discussion (provider_id, native_id, merge_request_id, resolved, created_at)
                    VALUES (?, ?, ?, false, ?) RETURNING id
                    """, providerId, "discussion-" + nativeIds.incrementAndGet(), change.id(), at);
            fixtureRows.update(
                    """
                    INSERT INTO gitlab.note (provider_id, native_id, merge_request_id, discussion_id, author_id, body,
                        new_path, new_line, created_at)
                    VALUES (?, ?, ?, ?, ?, 'An inline reply.', 'src/Main.java', 12, ?)
                    """, providerId, nativeIds.incrementAndGet(), change.id(), discussion, developer.getId(), at);
            return;
        }
        long thread = inserted("""
                INSERT INTO github.review_thread (provider_id, native_id, pull_request_id, state, path, line, created_at)
                VALUES (?, ?, ?, 'UNRESOLVED', 'src/Main.java', 12, ?) RETURNING id
                """, providerId, nativeIds.incrementAndGet(), change.id(), at);
        fixtureRows.update(
                """
                INSERT INTO github.review_comment (provider_id, native_id, pull_request_id, review_id, thread_id, author_id,
                    body, path, line, original_line, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'An inline reply.', 'src/Main.java', 12, 12, ?)
                """,
                providerId,
                nativeIds.incrementAndGet(),
                change.id(),
                reviewed(change, developer),
                thread,
                developer.getId(),
                at);
    }

    /** A review of GitHub, or an approval of GitLab. */
    private long reviewed(Work change, User reviewer) {
        var at = Timestamp.from(yesterday);
        if (!change.place().gitHub()) return inserted("""
                    INSERT INTO gitlab.approval (merge_request_id, user_id, approved_at) VALUES (?, ?, ?) RETURNING id
                    """, change.id(), reviewer.getId(), at);
        return inserted("""
                INSERT INTO github.review (provider_id, native_id, pull_request_id, author_id, state, is_dismissed, body,
                    submitted_at)
                VALUES (?, ?, ?, ?, 'COMMENTED', false, 'A comment.', ?) RETURNING id
                """, provider.getId(), nativeIds.incrementAndGet(), change.id(), reviewer.getId(), at);
    }

    private long inserted(String sql, @Nullable Object... values) {
        return Objects.requireNonNull(fixtureRows.queryForObject(sql, Long.class, values));
    }
}
