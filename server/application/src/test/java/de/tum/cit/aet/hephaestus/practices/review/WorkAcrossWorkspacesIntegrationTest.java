package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.ResultFacts;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.ReviewLookupData.Mirrored;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One call resolves a piece of work across the caller's workspaces. Every entry must equal what the workspace's own
 * routes return to the same caller, so the tests compare each entry with those routes (the oracle) as well as with the
 * rule under test: the call may only narrow the caller's memberships, never widen what a route returns.
 */
class WorkAcrossWorkspacesIntegrationTest extends BaseIntegrationTest {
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
    SqlRequestTrace trace;

    @Autowired
    JsonMapper json;

    // ReviewIntegrationData records no source custody, so no row is permitted unless a test says so; permit
    // same-workspace rows of the listed workspaces, as the other review-evidence tests do.
    @MockitoBean
    EvidenceAuthorization evidence;

    final Set<Long> permitted = ConcurrentHashMap.newKeySet();

    /** One work in two workspaces of one caller, each with one recorded result of the caller. */
    record TwoWorkspaces(Scenario first, Scenario second, String url) {
        String token() {
            return ReviewIntegrationData.memberToken(first);
        }
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        permitted.clear();
        Mockito.when(evidence.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenAnswer(call -> {
                    long workspace = call.getArgument(0);
                    Collection<ResultFacts> rows = call.getArgument(1);
                    return permitted.contains(workspace)
                            ? rows.stream()
                                    .filter(row -> row.workspaceId() == workspace)
                                    .map(ResultFacts::id)
                                    .collect(Collectors.toSet())
                            : Set.<UUID>of();
                });
    }

    TwoWorkspaces twoWorkspaces() {
        var first = data.scenario();
        var other = data.inAnotherWorkspace(first);
        join(first.account(), other.workspace(), Membership.WorkspaceRole.MEMBER);
        Mirrored mirrored = lookup.mirror(first.workspace(), IdentityProviderType.GITHUB, true);
        ItemRef firstItem = lookup.register(first.workspace(), mirrored, true);
        ItemRef secondItem = lookup.monitorToo(other.workspace(), IdentityProviderType.GITHUB, mirrored, true);
        var onFirst = onWork(first.workspace(), first.account(), first.practice(), firstItem);
        var onSecond = onWork(other.workspace(), first.account(), other.practice(), secondItem);
        data.result(onFirst, ResultOutcome.NOT_MET, Instant.now().minusSeconds(60));
        data.result(onSecond, ResultOutcome.NOT_MET, Instant.now().minusSeconds(60));
        return new TwoWorkspaces(onFirst, onSecond, mirrored.url());
    }

    Scenario onWork(Workspace workspace, Account account, Practice practice, ItemRef ref) {
        return new Scenario(
                workspace, account, practice, items.findById(ref.itemId()).orElseThrow());
    }

    static boolean absent(JsonNode node) {
        return node.isMissingNode() || node.isNull();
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

    List<String> slugs(JsonNode answer) {
        return answer.get("workspaces")
                .valueStream()
                .map(entry -> entry.get("workspace").get("slug").asString())
                .toList();
    }

    /** The entry is what the workspace's own routes return to this caller, route for route. */
    void assertEqualToTheWorkspaceRoutes(JsonNode entry, String token, String url) {
        String slug = entry.get("workspace").get("slug").asString();
        var context = route(token, slug, "/practices/review-context", "url", url);
        assertThat(entry.get("context")).isEqualTo(context);
        assertThat(entry.get("feedback")).isEqualTo(route(token, slug, "/practices/feedback/on-work", "url", url));
        String itemId = context.get("item").get("id").asString();
        assertThat(entry.get("results"))
                .isEqualTo(route(
                        token,
                        slug,
                        "/practices/results",
                        "itemId",
                        itemId,
                        "displayableOnly",
                        "true",
                        "sort",
                        "ACTIONABILITY",
                        "size",
                        "25"));
        var reviews = route(token, slug, "/practices/items/" + itemId + "/reviews", "size", "1");
        if (reviews.get("content").isEmpty()) {
            assertThat(absent(entry.path("trace"))).as("no review, no trace").isTrue();
            return;
        }
        String reviewId = reviews.get("content").get(0).get("review").get("id").asString();
        var own = http.get()
                .uri(b -> b.path("/workspaces/" + slug + "/practices/items/" + itemId + "/own-trace")
                        .queryParam("reviewId", reviewId)
                        .build())
                .headers(h -> h.setBearerAuth(token))
                .exchange();
        // A review that the caller may not read says 404 there and nothing here.
        var status = own.returnResult(Void.class).getStatus().value();
        if (status == 404) {
            assertThat(absent(entry.path("trace")))
                    .as("a trace the route refuses")
                    .isTrue();
        } else {
            assertThat(status).isEqualTo(200);
            assertThat(entry.path("trace"))
                    .isEqualTo(route(token, slug, "/practices/items/" + itemId + "/own-trace", "reviewId", reviewId));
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
        answer.get("workspaces").forEach(entry -> {
            assertThat(entry.get("workspace").get("displayName").asString()).isNotBlank();
            assertThat(entry.get("results").get("content").size()).isEqualTo(1);
            assertEqualToTheWorkspaceRoutes(entry, two.token(), two.url());
        });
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
                .findByWorkspace_IdAndId_AccountId(
                        two.second().workspace().getId(),
                        Objects.requireNonNull(two.first().account().getId()))
                .orElseThrow();
        membership.departByProvider(Instant.now());
        memberships.saveAndFlush(membership);

        assertThat(slugs(resolve(two.token(), two.url())))
                .containsExactly(two.first().workspace().getWorkspaceSlug());
    }

    // Case: another account's workspace.
    @Test
    void shouldNeverListAWorkspaceOfAnotherAccount() {
        var two = twoWorkspaces();
        // The stranger belongs to a workspace of its own, which does not know the work.
        var stranger = data.member(data.scenario().workspace().getId());

        assertThat(slugs(resolve(two.token(), two.url()))).hasSize(2);
        assertThat(slugs(resolve("mock-jwt-member-" + stranger.getId(), two.url())))
                .isEmpty();
    }

    // Case: no match.
    @Test
    void shouldAnswerAnEmptyListWhenNoWorkspaceKnowsTheWork() {
        var two = twoWorkspaces();

        var answer = resolve(two.token(), "https://github.com/unknown/project/pull/1");

        assertThat(answer.get("workspaces").isArray()).isTrue();
        assertThat(answer.get("workspaces")).isEmpty();
    }

    // Case: a provider type that is not GitHub or GitLab.
    @Test
    void shouldLeaveOutAWorkspaceWhoseOnlyConnectionIsNotGitHubOrGitLab() {
        var two = twoWorkspaces();
        var docs = data.inAnotherWorkspace(two.first());
        join(two.first().account(), docs.workspace(), Membership.WorkspaceRole.MEMBER);
        lookup.connectOutline(docs.workspace());

        assertThat(slugs(resolve(two.token(), two.url())))
                .doesNotContain(docs.workspace().getWorkspaceSlug())
                .hasSize(2);
    }

    // Case: withheld feedback.
    @Test
    void shouldKeepFeedbackWithheldWhenTheWorkspaceRoutesWithholdIt() {
        var two = twoWorkspaces();
        permitted.add(two.first().workspace().getId());

        var answer = resolve(two.token(), two.url());

        for (var entry : answer.get("workspaces")) {
            boolean shown = entry.get("workspace")
                    .get("slug")
                    .asString()
                    .equals(two.first().workspace().getWorkspaceSlug());
            var rows = entry.get("results").get("content");
            assertThat(rows.size()).isEqualTo(1);
            // A withheld row stays in the list without its words, exactly as the workspace's own route lists it.
            assertThat(absent(rows.get(0).path("summary"))).isEqualTo(!shown);
            if (!shown) {
                assertThat(rows.get(0).path("problems").size()).isZero();
            }
            if (!shown) {
                for (var result : entry.path("trace").path("results")) {
                    assertThat(absent(result.path("summary"))).isTrue();
                }
            }
            assertEqualToTheWorkspaceRoutes(entry, two.token(), two.url());
        }
    }

    // Case: unauthenticated.
    @Test
    void shouldRefuseAnUnauthenticatedCaller() {
        http.get()
                .uri(b -> b.path("/user/work")
                        .queryParam("url", "https://github.com/owner/project/pull/1")
                        .build())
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

    // Query count: the memberships bound the work, so a workspace that does not know the work costs only its own
    // lookup.
    @Test
    void shouldReadOnlyTheCallersOwnMembershipsWhenCountingQueries() {
        var two = twoWorkspaces();
        permitted.add(two.first().workspace().getId());
        permitted.add(two.second().workspace().getId());
        var stranger = data.member(data.scenario().workspace().getId());
        // The first call of a path loads caches that later calls reuse.
        resolveMeasured(two.token(), two.url());
        var matchingTwo = resolveMeasured(two.token(), two.url());
        var matchingNone = resolveMeasured("mock-jwt-member-" + stranger.getId(), two.url());
        System.out.printf(
                Locale.ROOT,
                "WORK_ACROSS_SQL\tmemberships=2 matching=2\tstatements=%d\tmemberships=1 matching=0\tstatements=%d%n",
                matchingTwo.size(),
                matchingNone.size());
        matchingTwo.stream()
                .map(sql -> sql.replaceAll("\\s+", " ").strip())
                .collect(Collectors.groupingBy(sql -> sql, Collectors.counting()))
                .entrySet()
                .stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(12)
                .forEach(entry -> System.out.printf(
                        Locale.ROOT,
                        "WORK_ACROSS_SQL_REPEATED\t%d\t%s%n",
                        entry.getValue(),
                        entry.getKey().substring(0, Math.min(160, entry.getKey().length()))));
        int old = oldRoutesCost(two.token(), two.first().workspace().getWorkspaceSlug(), two.url())
                + oldRoutesCost(two.token(), two.second().workspace().getWorkspaceSlug(), two.url());
        System.out.printf(Locale.ROOT, "WORK_ACROSS_SQL_OLD_ROUTES\tmatching=2\tstatements=%d%n", old);
        assertThat(matchingNone).isNotEmpty();
        assertThat(matchingTwo.size()).isGreaterThan(matchingNone.size());
    }

    /** The statements of the five requests the extension used to make for one matching workspace. */
    int oldRoutesCost(String token, String slug, String url) {
        var context = route(token, slug, "/practices/review-context", "url", url);
        String itemId = context.get("item").get("id").asString();
        String reviewId = route(token, slug, "/practices/items/" + itemId + "/reviews", "size", "1")
                .get("content")
                .get(0)
                .get("review")
                .get("id")
                .asString();
        int total = 0;
        for (String[] request : List.of(
                new String[] {"/practices/review-context", "url", url},
                new String[] {"/practices/feedback/on-work", "url", url},
                new String[] {
                    "/practices/results",
                    "itemId",
                    itemId,
                    "displayableOnly",
                    "true",
                    "sort",
                    "ACTIONABILITY",
                    "size",
                    "25"
                },
                new String[] {"/practices/items/" + itemId + "/reviews", "size", "1"},
                new String[] {"/practices/items/" + itemId + "/own-trace", "reviewId", reviewId})) {
            total += trace.measure(
                            http,
                            client -> client.get()
                                    .uri(b -> {
                                        b.path("/workspaces/" + slug + request[0]);
                                        for (int i = 1; i < request.length; i += 2)
                                            b.queryParam(request[i], request[i + 1]);
                                        return b.build();
                                    })
                                    .headers(h -> h.setBearerAuth(token))
                                    .exchange()
                                    .expectStatus()
                                    .isOk()
                                    .expectBody(Void.class)
                                    .returnResult())
                    .sql()
                    .size();
        }
        return total;
    }

    List<String> resolveMeasured(String token, String url) {
        return trace.measure(
                        http,
                        client -> client.get()
                                .uri(b -> b.path("/user/work")
                                        .queryParam("url", url)
                                        .build())
                                .headers(h -> h.setBearerAuth(token))
                                .exchange()
                                .expectStatus()
                                .isOk()
                                .expectBody(Void.class)
                                .returnResult())
                .sql();
    }
}
