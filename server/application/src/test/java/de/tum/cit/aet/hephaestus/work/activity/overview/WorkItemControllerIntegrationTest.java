package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The list, the counts and the durations of stored work answer only with what the reader may open in the tool. */
@WithUser
class WorkItemControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String WORK = "/workspaces/{workspaceSlug}/work";

    @Autowired
    private WebTestClient http;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositorySyncTargets syncTargets;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicLong nativeIds = new AtomicLong(410_000);

    private IdentityProvider provider = new IdentityProvider();

    @Test
    void shouldListAndCountOnlyWorkOfRepositoriesThatTheReaderMayRead() {
        provider = ensureGitHubProvider();
        User reader = persistUser("testuser");
        Workspace workspace = createWorkspace("work-items", "Work items", "work-items", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Workspace other = createWorkspace("work-items-b", "Other items", "work-items-b", AccountType.ORG, reader);
        connectActivitySource(other, provider);

        Repository open = repository();
        Repository closed = repository();
        for (Repository repository : new Repository[] {open, closed}) {
            monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, repository.getNameWithOwner(), repository.getNativeId()));
        }
        listed(workspace, open, reader);
        listed(workspace, closed);
        String shown = pull(workspace, open, reader, 7, "Restore the route");
        pull(workspace, closed, reader, 8, "Rotate the key");

        get(workspace, "/items")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(shown)
                .jsonPath("$.content[0].tool")
                .isEqualTo("GITHUB")
                .jsonPath("$.content[0].reference.title")
                .isEqualTo("Restore the route")
                .jsonPath("$.content[0].state")
                .isEqualTo("open")
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get(workspace, "/counts?by=place")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total.count")
                .isEqualTo(1)
                .jsonPath("$.groups.length()")
                .isEqualTo(1)
                .jsonPath("$.groups[0].by.place")
                .isEqualTo("github.repository." + open.getId())
                .jsonPath("$.groups[0].count.count")
                .isEqualTo(1);
        get(workspace, "/items?kind=scm.issue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(workspace, "/items?place=github.repository." + closed.getId())
                .expectBody()
                .jsonPath("$.content[0]")
                .doesNotExist();

        get(other, "/items")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(other, "/counts?by=place")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .doesNotExist()
                .jsonPath("$.groups")
                .isEmpty();

        get(workspace, "/items?owner=1").expectStatus().isBadRequest().expectBody(Void.class);
        get(workspace, "/items?tool=SLACK&state=open")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        get(workspace, "/counts?tool=SLACK").expectStatus().isBadRequest().expectBody(Void.class);
        get(workspace, "/durations?measure=merge&person=me")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        listed(workspace, open);
        get(workspace, "/items")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(workspace, "/counts?by=place")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .doesNotExist()
                .jsonPath("$.groups")
                .isEmpty();
    }

    @Test
    void shouldCountAndMeasureOnlyReadableWorkAndListExactlyWhatItCounted() {
        provider = ensureGitHubProvider();
        User reader = persistUser("testuser");
        User peer = persistUser("peer");
        Workspace workspace = createWorkspace("work-counts", "Work counts", "work-counts", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Repository open = repository();
        Repository closed = repository();
        for (Repository repository : new Repository[] {open, closed}) {
            monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                    workspace, repository.getNameWithOwner(), repository.getNativeId()));
        }
        listed(workspace, open, reader);
        listed(workspace, closed);

        pull(workspace, open, reader, 1, "Draft", "2026-12-21T09:00:00Z", work -> work.setDraft(true));
        long asked = Long.parseLong(pull(workspace, open, reader, 2, "Asked", "2026-12-22T09:00:00Z", work -> {}));
        String early = pull(workspace, open, reader, 3, "Early", "2026-12-22T10:00:00Z", work -> {
            work.setState(Issue.State.MERGED);
            work.setMergedAt(Instant.parse("2026-12-23T10:00:00Z"));
        });
        pull(workspace, open, reader, 4, "Late", "2026-12-28T10:00:00Z", work -> {
            work.setState(Issue.State.MERGED);
            work.setMergedAt(Instant.parse("2026-12-28T12:00:00Z"));
        });
        pull(workspace, closed, reader, 5, "Unreadable", "2026-12-22T10:00:00Z", work -> {
            work.setState(Issue.State.MERGED);
            work.setMergedAt(Instant.parse("2026-12-23T11:00:00Z"));
        });
        jdbc.update("""
                INSERT INTO pull_request_requested_reviewers(pull_request_id,user_id,requested_at,requested_by_id)
                SELECT source_id,?,CAST('2026-12-22T09:30:00Z' AS timestamptz),? FROM item WHERE id=?
                """, peer.getId(), reader.getId(), asked);
        jdbc.update("""
                INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,author_id,submitted_at,state,
                    is_dismissed,body)
                SELECT ?,?,source_id,?,CAST('2026-12-22T12:00:00Z' AS timestamptz),'COMMENTED',false,''
                FROM item WHERE id=?
                """, nativeIds.incrementAndGet(), provider.getId(), peer.getId(), Long.parseLong(early));

        var lanes = body(workspace, "/counts?by=lane");
        assertThat(count(lanes.get("total"))).isEqualTo(2);
        assertThat(groups(lanes)).containsExactlyInAnyOrderEntriesOf(Map.of("draft", 1, "review", 1));

        var days = body(workspace, "/counts?stage=merged&from=2026-12-21&to=2026-12-30&by=day");
        assertThat(count(days.get("total"))).isEqualTo(2);
        assertThat(groups(days)).containsExactlyInAnyOrderEntriesOf(Map.of("2026-12-23", 1, "2026-12-28", 1));
        assertThat(asMap(asMap(days.get("total")).get("before")).get("count")).isEqualTo(0);
        var day = asList(days.get("groups")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .filter(group -> asMap(group.get("by")).containsValue("2026-12-23"))
                .findFirst()
                .orElseThrow();
        // The query of a count lists exactly the counted items.
        var counted = body(workspace, "/items?" + asMap(day.get("count")).get("query"));
        assertThat(asList(counted.get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row).get("id")).isEqualTo(early));

        var weeks = body(workspace, "/counts?stage=merged&from=2026-12-21&to=2026-12-30&by=week");
        assertThat(groups(weeks)).containsExactlyInAnyOrderEntriesOf(Map.of("2026-12-21", 1, "2026-12-28", 1));

        var merge = asMap(asList(body(workspace, "/durations?measure=merge").get("groups"))
                .getFirst());
        assertThat(count(merge.get("n"))).isEqualTo(2);
        assertThat(String.valueOf(merge.get("median"))).isEqualTo("46800");
        var review =
                asMap(asList(body(workspace, "/durations?measure=first-review").get("groups"))
                        .getFirst());
        assertThat(count(review.get("n"))).isEqualTo(1);
        assertThat(String.valueOf(review.get("median"))).isEqualTo("7200");

        // The links to the work of a person and of a place, never with work that the reader may not open.
        String place = "place=github.repository." + open.getId();
        String peerWork = "/items?person=github.account." + peer.getId();
        assertThat(titles(workspace, "/items?person=me&role=author"))
                .containsExactlyInAnyOrder("Draft", "Asked", "Early", "Late");
        assertThat(titles(workspace, peerWork)).containsExactlyInAnyOrder("Asked", "Early");
        assertThat(titles(workspace, peerWork + "&role=reviewed&" + place)).containsExactly("Early");
        assertThat(titles(workspace, peerWork + "&role=author")).isEmpty();
        assertThat(titles(workspace, "/items?person=github.account.999999999")).isEmpty();

        get(workspace, "/counts?by=day").expectStatus().isBadRequest().expectBody(Void.class);
        // The age of a request selects the reader's own reviews, and never those of another person.
        String old = "?waits=review&olderThan=P7D";
        get(workspace, "/items" + old + "&waitsFor=me").expectStatus().isOk().expectBody(Void.class);
        get(workspace, "/items" + old + "&waitsFor=member.1")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        get(workspace, "/items" + old + "&person=member.1")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        get(workspace, "/counts" + old + "&by=person")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        get(workspace, "/durations").expectStatus().isBadRequest().expectBody(Void.class);

        // Hidden stays hidden when the account is no longer linked.
        String reviewers = "/counts?by=person&role=reviewer";
        assertThat(body(workspace, reviewers).toString()).contains("github.account." + peer.getId());
        assertThat(body(workspace, "/items").toString()).contains("peer");
        var hidden = ensureMembership(workspace, peer, WorkspaceRole.MEMBER);
        hidden.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(hidden);
        jdbc.update("UPDATE identity SET disabled_at=now() WHERE account_id=?", hidden.getAccountId());
        assertThat(titles(workspace, peerWork)).isEmpty();
        assertThat(body(workspace, "/items").toString()).doesNotContain("peer");
        assertThat(asList(body(workspace, reviewers).get("groups"))).isEmpty();

        listed(workspace, open);
        assertThat(body(workspace, "/counts?by=lane")).doesNotContainKey("total");
        assertThat(asList(body(workspace, "/durations?measure=merge").get("groups")))
                .isEmpty();
    }

    @Test
    void shouldKeepIssuesAndCodeFactsFromAReaderWhomGitLabGivesOnlyTheMergeRequests(
            @Autowired WorkReads reads, @Autowired WorkItemRows rows) {
        provider = ensureGitLabProvider();
        User reader =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "gitlab-reader", provider));
        Workspace workspace = createWorkspace("work-kinds", "Work kinds", "work-kinds", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Repository project = repository();
        monitors.saveAndFlush(
                WorkspaceTestFixtures.repositoryMonitor(workspace, project.getNameWithOwner(), project.getNativeId()));
        listed(workspace, project, reader);
        pull(workspace, project, reader, 9, "Failed checks", "2026-12-22T09:00:00Z", work -> {
            work.setHeadRefOid("a".repeat(40));
            work.setHeadRefName("fix/route");
            work.observeHeadChecks("a".repeat(40), CheckState.FAILURE, true, Instant.parse("2026-12-22T09:30:00Z"));
        });
        long space = Objects.requireNonNull(workspace.getId());
        long account = accountId(reader);

        access(project, "PRIVATE", "PRIVATE", "PRIVATE");
        assertThat(lanes(reads, space, account)).containsExactly(Map.of("lane", "failed"));
        assertThat(only(rows, space, account).sourceBranch()).isEqualTo("fix/route");
        // The reader may read issues and there are none: a true zero.
        var issues = reads.counts(space, account, query("kind", "scm.issue"), List.of());
        assertThat(Objects.requireNonNull(issues.total()).count()).isZero();

        access(project, "DISABLED", "PRIVATE", "DISABLED");
        assertThat(lanes(reads, space, account)).containsExactly(Map.of("lane", "none"));
        assertThat(only(rows, space, account).sourceBranch()).isNull();
        assertThat(reads.counts(space, account, query("kind", "scm.issue"), List.of())
                        .total())
                .isNull();

        access(project, "PRIVATE", "DISABLED", "DISABLED");
        assertThat(reads.counts(space, account, query("kind", "scm.pull_request"), List.of())
                        .total())
                .isNull();
    }

    private void access(Repository project, String issues, String changes, String files) {
        jdbc.update("""
                UPDATE repository SET issues_access=?,merge_requests_access=?,repository_access=?,
                    feature_access_read_at=now() - interval '1 minute' WHERE id=?
                """, issues, changes, files, project.getId());
    }

    private static List<Map<String, String>> lanes(WorkReads reads, long workspace, long account) {
        return reads.counts(workspace, account, query("tool", "GITLAB"), List.of("lane")).groups().stream()
                .map(WorkCountsDTO.WorkCountGroupDTO::by)
                .toList();
    }

    private static WorkItemRowDTO only(WorkItemRows rows, long workspace, long account) {
        var filter = new WorkItemRows.Filter(query("tool", "GITLAB"), null, null, null, null, null, Instant.now());
        var content = rows.page(workspace, account, filter, false, null, 5).content();
        assertThat(content).hasSize(1);
        return content.getFirst();
    }

    private static WorkItemQuery query(String key, String value) {
        return WorkItemQuery.parse(Map.of(key, List.of(value)), Set.of());
    }

    private Map<String, Object> body(Workspace workspace, String path) {
        return Objects.requireNonNull(get(workspace, path)
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    private List<String> titles(Workspace workspace, String path) {
        return asList(body(workspace, path).get("content")).stream()
                .map(row -> String.valueOf(asMap(asMap(row).get("reference")).get("title")))
                .toList();
    }

    /** The count of each group by the value of its one key. */
    private static Map<String, Integer> groups(Map<String, Object> counts) {
        return asList(counts.get("groups")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .collect(Collectors.toMap(
                        group -> String.valueOf(
                                asMap(group.get("by")).values().iterator().next()),
                        group -> count(group.get("count"))));
    }

    private static int count(@Nullable Object counted) {
        return ((Number) Objects.requireNonNull(asMap(counted).get("count"))).intValue();
    }

    @SuppressWarnings("unchecked") // parsed JSON
    private static Map<String, Object> asMap(@Nullable Object value) {
        return (Map<String, Object>) Objects.requireNonNull(value);
    }

    @SuppressWarnings("unchecked") // parsed JSON
    private static List<Object> asList(@Nullable Object value) {
        return (List<Object>) Objects.requireNonNull(value);
    }

    private String pull(Workspace workspace, Repository repository, User author, int number, String title) {
        return pull(workspace, repository, author, number, title, "2026-03-04T12:00:00Z", work -> {});
    }

    private String pull(
            Workspace workspace,
            Repository repository,
            User author,
            int number,
            String title,
            String opened,
            Consumer<PullRequest> facts) {
        long space = Objects.requireNonNull(workspace.getId());
        var root = index.importRoot(
                new ItemRegistration(
                        space, ScmItemEvents.REPOSITORY, Objects.requireNonNull(repository.getId()), null, null),
                WorkspaceTestFixtures.sourceId(space));
        var work = new PullRequest();
        work.setNativeId(nativeIds.incrementAndGet());
        work.setProviderId(repository.getProviderId());
        work.setRepository(repository);
        work.setAuthor(author);
        work.setNumber(number);
        work.setTitle(title);
        work.setState(Issue.State.OPEN);
        work.setCreatedAt(Instant.parse(opened));
        work.setUpdatedAt(Instant.parse(opened).plusSeconds(86_400));
        facts.accept(work);
        var stored = pulls.saveAndFlush(work);
        var item = index.upsert(
                new ItemRegistration(space, ScmItemEvents.PULL_REQUEST, stored.getId(), root.itemId(), null));
        return Long.toString(item.itemId());
    }

    private Repository repository() {
        long nativeId = nativeIds.incrementAndGet();
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("repository-" + nativeId);
        repository.setNameWithOwner("readers/repository-" + nativeId);
        repository.setHtmlUrl(provider.getServerUrl() + "/readers/repository-" + nativeId);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setPrivate(true);
        repository.setDefaultBranch("main");
        return repositories.save(repository);
    }

    /** One sync of {@code target} listed exactly {@code readers}. */
    private void listed(Workspace target, Repository repository, User... readers) {
        long space = Objects.requireNonNull(target.getId());
        var monitor = monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                        space, WorkspaceTestFixtures.sourceId(space), repository.getNativeId())
                .orElseThrow();
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        monitor.getWorkspaceId(),
                        monitor.getId(),
                        monitor.getNativeId(),
                        Objects.requireNonNull(provider.getId())),
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(User::getNativeId).collect(Collectors.toSet())));
    }

    private WebTestClient.ResponseSpec get(Workspace workspace, String path) {
        return http.get()
                .uri(WORK + path, Objects.requireNonNull(workspace.getWorkspaceSlug()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
