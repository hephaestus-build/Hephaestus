package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberWorkspaces;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLookupData.Mirrored;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One call resolves a piece of work across the caller's workspaces. Every entry must equal what the workspace's own
 * routes return to the same caller, so the tests compare each entry with those routes (the oracle) as well as with the
 * rule under test: the call may only narrow the caller's memberships, never widen what a route returns.
 */
class WorkAcrossWorkspacesIntegrationTest extends BaseIntegrationTest {
    private static final String UNKNOWN_WORK = "https://github.com/unknown/project/pull/1";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    WebTestClient http;

    @Autowired
    ItemRepository items;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    MembershipRepository memberships;

    @Autowired
    MemberWorkspaces memberWorkspaces;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    SqlRequestTrace trace;

    @Autowired
    JsonMapper json;

    @Autowired
    MeterRegistry meters;

    // ReviewIntegrationData records no source custody, so no row is permitted unless a test says so; permit
    // same-workspace rows of the listed workspaces, as the other review-evidence tests do.
    @MockitoBean
    EvidenceAuthorization evidenceAuthorization;

    final Set<Long> permitted = ConcurrentHashMap.newKeySet();

    /** One work in two workspaces of one caller, each with one recorded check of the caller. */
    record TwoWorkspaces(Scenario first, Scenario second, Mirrored mirrored) {
        String token() {
            return ReviewIntegrationData.memberToken(first);
        }

        String url() {
            return mirrored.url();
        }

        long accountId() {
            return Objects.requireNonNull(first.account().getId());
        }
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        permitted.clear();
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Collection<CheckFacts> rows = call.getArgument(1);
                    return permitted.contains(workspace)
                            ? rows.stream()
                                    .filter(row -> row.workspaceId() == workspace)
                                    .map(CheckFacts::id)
                                    .collect(Collectors.toSet())
                            : Set.<UUID>of();
                });
    }

    TwoWorkspaces twoWorkspaces(Membership.WorkspaceRole secondRole) {
        var first = data.scenario();
        var other = data.inAnotherWorkspace(first);
        join(first.account(), other.workspace(), secondRole);
        Mirrored mirrored = lookup.mirror(first.workspace(), IdentityProviderType.GITHUB, true);
        ItemRef firstItem = lookup.register(first.workspace(), mirrored);
        ItemRef secondItem = lookup.monitorToo(other.workspace(), IdentityProviderType.GITHUB, mirrored);
        var onFirst = onWork(first.workspace(), first.account(), first.practice(), firstItem);
        var onSecond = onWork(other.workspace(), first.account(), other.practice(), secondItem);
        data.check(onFirst, CheckOutcome.NOT_MET, Instant.now().minusSeconds(60));
        data.check(onSecond, CheckOutcome.NOT_MET, Instant.now().minusSeconds(60));
        return new TwoWorkspaces(onFirst, onSecond, mirrored);
    }

    TwoWorkspaces twoWorkspaces() {
        return twoWorkspaces(Membership.WorkspaceRole.MEMBER);
    }

    Scenario onWork(Workspace workspace, Account account, Practice practice, ItemRef ref) {
        return new Scenario(
                workspace, account, practice, WorkFixtures.item(items, ref).orElseThrow());
    }

    void join(Account account, Workspace workspace, Membership.WorkspaceRole role) {
        var membership = new Membership();
        membership.setId(new Membership.Id(workspace.getId(), account.getId()));
        membership.setWorkspace(workspace);
        membership.setRole(role);
        memberships.saveAndFlush(membership);
    }

    JsonNode resolve(String token, String url) {
        return body(http.get()
                .uri(b -> b.path("/user/work").queryParam("url", url).build())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk());
    }

    JsonNode route(String token, String workspaceSlug, String path, String... query) {
        return body(http.get()
                .uri(b -> {
                    b.path("/workspaces/" + workspaceSlug + path);
                    for (int i = 0; i < query.length; i += 2) b.queryParam(query[i], query[i + 1]);
                    return b.build();
                })
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk());
    }

    JsonNode body(WebTestClient.ResponseSpec spec) {
        return json.readTree(spec.expectBody(String.class).returnResult().getResponseBody());
    }

    static List<String> slugs(JsonNode answer) {
        return answer.get("workspaces")
                .valueStream()
                .map(entry -> entry.get("workspace").get("slug").asString())
                .toList();
    }

    static JsonNode entry(JsonNode answer, Workspace workspace) {
        return answer.get("workspaces")
                .valueStream()
                .filter(found -> found.get("workspace").get("slug").asString().equals(workspace.getWorkspaceSlug()))
                .findFirst()
                .orElseThrow();
    }

    /** The workspace's own trace without the progress, which only a read with a stream beside it has. */
    JsonNode ownTrace(String token, String workspaceSlug, String itemId, String reviewId) {
        var trace = (ObjectNode)
                route(token, workspaceSlug, "/evaluation/traces/items/" + itemId + "/mine", "reviewId", reviewId);
        for (var progress : List.of("live", "runs", "outcomes"))
            assertThat(trace.remove(progress)).as(progress).isNotNull();
        return trace;
    }

    /** The entry is what the workspace's own routes return to this caller, route for route. */
    void assertEqualToTheWorkspaceRoutes(JsonNode entry, String token, String url) {
        String slug = entry.get("workspace").get("slug").asString();
        var context = route(token, slug, "/practices/review-context", "url", url);
        assertThat(entry.get("context")).isEqualTo(context);
        assertThat(entry.get("traceUnavailable").asBoolean()).isFalse();
        String itemId = context.get("item").get("id").asString();
        var reviews = route(token, slug, "/practices/items/" + itemId + "/reviews", "size", "1");
        String reviewId = reviews.get("content").get(0).get("review").get("id").asString();
        assertThat(entry.get("trace")).isEqualTo(ownTrace(token, slug, itemId, reviewId));
    }

    @Test
    void shouldNotReturnAnotherMembersReceiptOrOneForAnotherItem() {
        var me = data.scenario();
        var ws = me.workspace();
        var mirrored = lookup.mirror(ws, IdentityProviderType.GITHUB, true);
        var work = onWork(ws, me.account(), me.practice(), lookup.register(ws, mirrored));
        data.requestedReview(
                work,
                ReviewStatus.QUEUED,
                Objects.requireNonNull(data.member(ws.getId()).getId()));
        data.requestedReview(
                data.onOtherWork(work),
                ReviewStatus.RUNNING,
                Objects.requireNonNull(me.account().getId()));

        var match = entry(resolve(ReviewIntegrationData.memberToken(me), mirrored.url()), ws);
        assertThat(match.has("trace")).isFalse();
        assertThat(match.get("traceUnavailable").asBoolean()).isFalse();
    }

    @Test
    void shouldFollowTheSameRequestBeforeItsFirstCheck() {
        var two = twoWorkspaces();
        var work = two.first();
        var ws = work.workspace();
        var request = data.requestedReview(work, ReviewStatus.QUEUED, two.accountId());
        for (var status : List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING, ReviewStatus.FAILED)) {
            if (status != ReviewStatus.QUEUED) {
                jdbc.update("""
                    UPDATE review SET status=?, admitted_at=now(),
                        completed_at=CASE WHEN ? THEN now() END,
                        stop_reason=CASE WHEN ? THEN 'PREPARATION_FAILED' END
                    WHERE workspace_id=? AND id=?
                    """, status.name(), status.isTerminal(), status.isTerminal(), ws.getId(), request.getId());
            }
            var answer = resolve(two.token(), two.url());
            var receipt = entry(answer, ws).get("trace");
            assertThat(receipt.get("review").get("id").asString())
                    .isEqualTo(request.getId().toString());
            assertThat(receipt.get("review").get("status").asString()).isEqualTo(status.name());
            assertThat(receipt.get("checks")).isEmpty();
            assertThat(receipt.get("events")).isEmpty();
            assertThat(receipt)
                    .isEqualTo(ownTrace(
                            two.token(),
                            ws.getWorkspaceSlug(),
                            work.item().getId().toString(),
                            request.getId().toString()));
            assertThat(entry(answer, two.second().workspace()).toString())
                    .doesNotContain(request.getId().toString());
        }
    }

    // Case: a member of two workspaces that both match.
    @Test
    void shouldListBothWorkspacesWhenTheCallerIsAMemberOfTwoThatBothMatch() {
        var two = twoWorkspaces();
        permitted.add(two.first().workspace().getId());
        permitted.add(two.second().workspace().getId());

        var answer = resolve(two.token(), two.url());

        var expected = List.of(two.first().workspace(), two.second().workspace()).stream()
                .sorted(Comparator.comparing(Workspace::getDisplayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Workspace::getWorkspaceSlug, String.CASE_INSENSITIVE_ORDER))
                .map(Workspace::getWorkspaceSlug)
                .toList();
        assertThat(slugs(answer)).isEqualTo(expected);
        assertThat(answer.get("unavailable")).isEmpty();
        answer.get("workspaces").forEach(entry -> {
            assertThat(entry.get("workspace").get("displayName").asString()).isNotBlank();
            assertEqualToTheWorkspaceRoutes(entry, two.token(), two.url());
        });
    }

    @Test
    void shouldAnswerAsTheWorkspaceRoutesDoWhenTheCallerIsAnAdmin() {
        var two = twoWorkspaces(Membership.WorkspaceRole.ADMIN);
        permitted.add(two.first().workspace().getId());
        permitted.add(two.second().workspace().getId());

        var admin = entry(resolve(two.token(), two.url()), two.second().workspace());

        assertThat(admin.get("context").get("canInspectReviewDetails").asBoolean())
                .isTrue();
        assertEqualToTheWorkspaceRoutes(admin, two.token(), two.url());
    }

    // Case: one workspace suspended.
    @Test
    void shouldLeaveOutASuspendedWorkspaceWhenTheCallerIsAMemberOfTwoThatBothMatch() {
        var two = twoWorkspaces();
        var suspended = workspaces.findById(two.second().workspace().getId()).orElseThrow();
        suspended.suspend();
        workspaces.saveAndFlush(suspended);

        assertThat(slugs(resolve(two.token(), two.url())))
                .containsExactly(two.first().workspace().getWorkspaceSlug());
    }

    // Case: membership removed.
    @Test
    void shouldLeaveOutAWorkspaceWhenTheCallerLeftIt() {
        var two = twoWorkspaces();
        var membership = memberships
                .findByWorkspace_IdAndId_AccountId(two.second().workspace().getId(), two.accountId())
                .orElseThrow();
        membership.departByProvider(Instant.now());
        memberships.saveAndFlush(membership);

        assertThat(slugs(resolve(two.token(), two.url())))
                .containsExactly(two.first().workspace().getWorkspaceSlug());
    }

    // Case: another account's workspace, which knows the same work.
    @Test
    void shouldNeverListAWorkspaceOfAnotherAccount() {
        var two = twoWorkspaces();
        var third = data.scenario();
        lookup.monitorToo(third.workspace(), IdentityProviderType.GITHUB, two.mirrored());

        assertThat(slugs(resolve(two.token(), two.url())))
                .containsExactlyInAnyOrder(
                        two.first().workspace().getWorkspaceSlug(),
                        two.second().workspace().getWorkspaceSlug());
        var own = resolve(ReviewIntegrationData.memberToken(third), two.url());
        assertThat(slugs(own)).containsExactly(third.workspace().getWorkspaceSlug());
        var match = entry(own, third.workspace());
        assertThat(match.has("trace")).isFalse();
        assertThat(match.get("traceUnavailable").asBoolean()).isFalse();
    }

    // Case: the caller's own personal space, which knows the work too.
    @Test
    void shouldNeverListAPersonalSpace() {
        var two = twoWorkspaces();
        // A personal slug is 16 characters of lowercase base32.
        String slug = "me--aaaaaaaaaaaaaaaa";
        long space = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES (?, 'Personal space', ?, 'USER', 'ACTIVE', 'PERSONAL', ?)"
                        + " RETURNING id",
                Long.class,
                slug,
                slug,
                two.accountId()));
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                space,
                two.accountId());
        lookup.monitorToo(workspaces.findById(space).orElseThrow(), IdentityProviderType.GITHUB, two.mirrored());

        assertThat(memberWorkspaces.activeScmWorkspaces(two.accountId()))
                .extracting(WorkspaceContext::slug)
                .containsExactlyInAnyOrder(
                        two.first().workspace().getWorkspaceSlug(),
                        two.second().workspace().getWorkspaceSlug());
        assertThat(slugs(resolve(two.token(), two.url()))).hasSize(2).doesNotContain(slug);
    }

    // Case: no match.
    @Test
    void shouldAnswerAnEmptyListWhenNoWorkspaceKnowsTheWork() {
        var two = twoWorkspaces();

        var answer = resolve(two.token(), UNKNOWN_WORK);

        assertThat(answer.get("workspaces").isArray()).isTrue();
        assertThat(answer.get("workspaces")).isEmpty();
        assertThat(answer.get("unavailable")).isEmpty();
    }

    // Case: a provider type that is not GitHub or GitLab.
    @Test
    void shouldLeaveOutAWorkspaceWhoseOnlyConnectionIsNotGitHubOrGitLab() {
        var two = twoWorkspaces();
        var docs = WorkspaceTestFixtures.activeWorkspace("s5-docs-" + UUID.randomUUID());
        docs.getFeatures().setPracticesEnabled(true);
        docs = workspaces.saveAndFlush(docs);
        join(two.first().account(), docs, Membership.WorkspaceRole.MEMBER);
        lookup.connectOutline(docs);

        assertThat(memberWorkspaces.activeScmWorkspaces(two.accountId()))
                .extracting(WorkspaceContext::slug)
                .containsExactlyInAnyOrder(
                        two.first().workspace().getWorkspaceSlug(),
                        two.second().workspace().getWorkspaceSlug());
    }

    // Case: withheld feedback. The caller asked for both reviews, so both traces exist; only one may carry words.
    @Test
    void shouldKeepWithheldWordsOutOfTheTrace() {
        var two = twoWorkspaces();
        permitted.add(two.first().workspace().getId());

        var answer = resolve(two.token(), two.url());

        var shown = entry(answer, two.first().workspace());
        assertThat(shown.get("trace").get("checks").size()).isOne();
        assertThat(shown.toString()).contains("Recorded check", "A recorded problem");
        var withheld = entry(answer, two.second().workspace());
        assertThat(withheld.get("trace").get("checks")).isEmpty();
        assertThat(withheld.toString()).doesNotContain("Recorded check", "A recorded problem");
        assertEqualToTheWorkspaceRoutes(withheld, two.token(), two.url());
    }

    // Case: the review status of one workspace cannot be read.
    @Test
    void shouldKeepTheWorkAndSayThatTheReviewStatusIsUnavailableWhenTheTraceFails() {
        var two = twoWorkspaces();
        Mockito.doThrow(new IllegalStateException("The evidence store is unavailable"))
                .when(evidenceAuthorization)
                .permitsAll(
                        ArgumentMatchers.eq(two.second().workspace().getId().longValue()),
                        ArgumentMatchers.anyCollection(),
                        ArgumentMatchers.any());
        var failures = meters.counter(PracticeMetrics.WORK_LOOKUP_FAILURES, "part", "trace");
        double before = failures.count();

        var answer = resolve(two.token(), two.url());

        assertThat(failures.count() - before).isOne();
        var broken = entry(answer, two.second().workspace());
        assertThat(broken.get("traceUnavailable").asBoolean()).isTrue();
        assertThat(broken.has("trace")).isFalse();
        assertThat(broken.get("context").get("item").get("id").asString()).isNotBlank();
        assertThat(entry(answer, two.first().workspace())
                        .get("traceUnavailable")
                        .asBoolean())
                .isFalse();
        assertThat(answer.get("unavailable")).isEmpty();
    }

    // Case: unauthenticated.
    @Test
    void shouldRefuseAnUnauthenticatedCaller() {
        http.get()
                .uri(b -> b.path("/user/work").queryParam("url", UNKNOWN_WORK).build())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseAnAddressThatIsNotHttps() {
        var two = twoWorkspaces();
        for (String url : List.of("/relative", "http://github.com/o/p/pull/1", "https://user@github.com/o/p/pull/1"))
            http.get()
                    .uri(b -> b.path("/user/work").queryParam("url", url).build())
                    .headers(h -> h.setBearerAuth(two.token()))
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
    }

    // Query count: a workspace that does not know the work costs only its own lookup.
    @Test
    void shouldCostASmallConstantForEachWorkspaceThatDoesNotKnowTheWork() {
        var one = data.scenario();
        lookup.mirror(one.workspace(), IdentityProviderType.GITHUB, true);
        String token = ReviewIntegrationData.memberToken(one);
        int withOne = cost(token, "/user/work", "url", UNKNOWN_WORK);
        for (int i = 0; i < 2; i++) {
            var other = data.scenario();
            lookup.mirror(other.workspace(), IdentityProviderType.GITHUB, true);
            join(one.account(), other.workspace(), Membership.WorkspaceRole.MEMBER);
        }

        var ofThree = statements(token, "/user/work", "url", UNKNOWN_WORK);
        int withThree = ofThree.size();

        // Two more workspaces, at one to six statements each.
        assertThat(withThree - withOne).as(String.join("\n", ofThree)).isBetween(2, 12);
    }

    /**
     * Each workspace that knows the work costs about what its review context and the own trace cost on its own routes,
     * which is what the answer carries for it.
     */
    @Test
    void shouldCostOneContextAndOneTraceForEachWorkspaceThatKnowsTheWork() {
        var one = data.scenario();
        var mirrored = lookup.mirror(one.workspace(), IdentityProviderType.GITHUB, true);
        var onWork = onWork(one.workspace(), one.account(), one.practice(), lookup.register(one.workspace(), mirrored));
        data.check(onWork, CheckOutcome.NOT_MET, Instant.now().minusSeconds(60));
        permitted.add(one.workspace().getId());
        String token = ReviewIntegrationData.memberToken(one);
        String url = mirrored.url();
        String slug = one.workspace().getWorkspaceSlug();
        String base = "/workspaces/" + slug;
        String itemId = route(token, slug, "/practices/review-context", "url", url)
                .get("item")
                .get("id")
                .asString();
        String reviewId = route(token, slug, "/practices/items/" + itemId + "/reviews", "size", "1")
                .get("content")
                .get(0)
                .get("review")
                .get("id")
                .asString();
        int reviewContext = cost(token, base + "/practices/review-context", "url", url);
        int ownTrace = cost(token, base + "/practices/items/" + itemId + "/reviews", "size", "1")
                + cost(token, base + "/evaluation/traces/items/" + itemId + "/mine", "reviewId", reviewId);
        int withOne = cost(token, "/user/work", "url", url);

        // The account's memberships and their connections are read once, whatever the number of workspaces.
        assertThat(withOne).isLessThanOrEqualTo(reviewContext + ownTrace + 5);

        for (int i = 0; i < 2; i++) {
            var other = data.inAnotherWorkspace(one);
            join(one.account(), other.workspace(), Membership.WorkspaceRole.MEMBER);
            var ref = lookup.monitorToo(other.workspace(), IdentityProviderType.GITHUB, mirrored);
            data.check(
                    onWork(other.workspace(), one.account(), other.practice(), ref),
                    CheckOutcome.NOT_MET,
                    Instant.now().minusSeconds(60));
            permitted.add(other.workspace().getId());
        }
        int withThree = cost(token, "/user/work", "url", url);

        assertThat(slugs(resolve(token, url))).hasSize(3);
        assertThat(withThree - withOne).isLessThanOrEqualTo(2 * (reviewContext + ownTrace));
    }

    /** The statements of one request, after a first one has loaded what later requests reuse. */
    int cost(String token, String path, String... query) {
        return statements(token, path, query).size();
    }

    private List<String> statements(String token, String path, String... query) {
        List<String> statements = List.of();
        for (int attempt = 0; attempt < 2; attempt++) {
            statements = trace.measure(
                            http,
                            client -> client.get()
                                    .uri(b -> {
                                        b.path(path);
                                        for (int i = 0; i < query.length; i += 2) b.queryParam(query[i], query[i + 1]);
                                        return b.build();
                                    })
                                    .headers(h -> h.setBearerAuth(token))
                                    .exchange()
                                    .expectStatus()
                                    .isOk()
                                    .expectBody(Void.class)
                                    .returnResult())
                    .sql();
        }
        return statements;
    }
}
