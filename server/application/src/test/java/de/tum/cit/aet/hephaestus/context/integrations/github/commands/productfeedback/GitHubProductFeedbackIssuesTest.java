package de.tum.cit.aet.hephaestus.context.integrations.github.commands.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Repository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRestApi;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationSuspendedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubAppInstallations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import mockwebserver3.SocketEffect;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GitHubProductFeedbackIssuesTest extends BaseUnitTest {
    private static final Repository REPOSITORY = new Repository(42, "R_repo", "owner/repo", 7, true);
    private static final Instant SINCE = Instant.parse("2026-10-30T00:00:00Z");
    private static final String ISSUE = """
            {"number":12,"node_id":"I_issue","html_url":"https://github.com/owner/repo/issues/12",
             "body":"report <!-- marker -->","user":{"login":"hephaestus[bot]"}}
            """;

    @Mock
    private GitHubAppTokenService app;

    private MockWebServer github;
    private GitHubAppInstallations installations;
    private GitHubCalls calls;
    private GitHubProductFeedbackIssues adapter;

    @BeforeEach
    void setUp() throws IOException {
        github = new MockWebServer();
        github.start();
        var standIn = GitHubCallsFixture.answeredBy(github.url("/").toString());
        installations = new GitHubAppInstallations(app, GitHubAppCallsFixture.over(standIn));
        calls = GitHubCallsFixture.over(standIn, "no workspace asks here", app);
        adapter = new GitHubProductFeedbackIssues(calls, installations, EgressGuards.open());
    }

    @AfterEach
    void tearDown() throws IOException {
        github.close();
    }

    @Test
    void shouldReturnUnknownWhenWriteReceivesServerError() {
        installationToken();
        respond(502, "upstream failure");
        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class)
                .hasMessageContaining("502");
        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("refusingGuards")
    void shouldHoldEveryWriteBeforeItReachesGitHubWhenTheGuardRefuses(OutboundEgressGuard guard) {
        var held = new GitHubProductFeedbackIssues(calls, installations, guard);
        List<ThrowingCallable> writes = List.of(
                () -> held.create(REPOSITORY, "title", "body", null),
                () -> held.transfer(new ProductFeedbackIssues.Issue(7, "I_7", "https://example.test/7"), REPOSITORY),
                () -> held.edit(REPOSITORY, 7, "title", "body"),
                () -> held.close(REPOSITORY, 7, "completed"),
                () -> held.comment(REPOSITORY, 7, "body"));

        assertThat(writes)
                .allSatisfy(write -> assertThatThrownBy(write).isInstanceOf(ProductFeedbackIssues.Held.class));
        assertThat(github.getRequestCount()).isZero();
    }

    static Stream<Named<OutboundEgressGuard>> refusingGuards() {
        return Stream.of(
                Named.of("silent mode", EgressGuards.of(() -> true, () -> false)),
                Named.of("restore barrier", EgressGuards.of(() -> false, () -> true)),
                Named.of("unreadable barrier", EgressGuards.of(() -> false, () -> {
                    throw new IllegalStateException("database unavailable");
                })));
    }

    @Test
    void shouldRefuseWhenWriteReceivesValidationError() {
        installationToken();
        respond(422, "{\"message\":\"secret body text\"}");
        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Refused.class)
                .hasMessageContaining("422")
                .hasMessageNotContaining("secret body text");
    }

    @Test
    void shouldBeLimitedUntilTheTimeThatGitHubNames() {
        installationToken();
        Instant reset = Instant.now().plusSeconds(600).truncatedTo(ChronoUnit.SECONDS);
        github.enqueue(new MockResponse.Builder()
                .code(403)
                .addHeader("x-ratelimit-remaining", "0")
                .addHeader("x-ratelimit-reset", Long.toString(reset.getEpochSecond()))
                .body("{}")
                .build());
        assertThatThrownBy(() -> adapter.comment(REPOSITORY, 12, "body"))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at " + reset)
                .satisfies(limited -> assertThat(limitOf(limited)).isEqualTo(reset));
    }

    @Test
    void shouldBeLimitedWhenRetryAfterNamesASecondaryLimit() {
        installationToken();
        github.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "120")
                .body("{}")
                .build());
        assertThatThrownBy(() -> adapter.edit(REPOSITORY, 12, "title", "body"))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at");
    }

    @Test
    void shouldLeaveAWriteOpenWhenGitHubEndedTheTokenEarly() {
        installationToken();
        respond(401, "{}");

        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);

        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    @Test
    void shouldRefuseWhenForbiddenWithoutRateLimit() {
        installationToken();
        respond(403, "{}");
        assertThatThrownBy(() -> adapter.close(REPOSITORY, 12, "completed"))
                .isInstanceOf(ProductFeedbackIssues.Refused.class);
    }

    @Test
    void shouldFindMarkerOnLaterPageAndCacheAppSlug() throws Exception {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        page("[]", "/repos/renamed/current/issues?page=2");
        respond(200, "[" + ISSUE + "]");
        assertThat(adapter.findByMarker(REPOSITORY, "<!-- marker -->", SINCE))
                .contains(new ProductFeedbackIssues.Issue(12, "I_issue", "https://github.com/owner/repo/issues/12"));
        assertRequest("GET", "/app", "app-jwt");
        RecordedRequest first = request();
        assertThat(first.getTarget())
                .isEqualTo(
                        "/repositories/42/issues?creator=hephaestus%5Bbot%5D&state=all&since=2026-10-30T00%3A00%3A00Z&per_page=100");
        assertThat(first.getHeaders().get("Authorization")).isEqualTo("Bearer installation-token");
        assertRequest("GET", "/repositories/42/issues?page=2", "installation-token");
        respond(200, "[]");
        assertThat(adapter.findByMarker(REPOSITORY, "<!-- marker -->", SINCE)).isEmpty();
        assertThat(github.getRequestCount()).isEqualTo(4);
    }

    @Test
    void shouldReturnUnknownWhenSecondMarkerPageFailsEvenAfterMatch() {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        page("[" + ISSUE + "]", "/repositories/42/issues?page=2");
        for (int attempt = 0; attempt < 3; attempt++) respond(502, "{}");
        assertThatThrownBy(() -> adapter.findByMarker(REPOSITORY, "<!-- marker -->", SINCE))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldReturnUnknownWhenSecondMarkerPageIsNotFound() {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        page("[]", "/repositories/42/issues?page=2");
        respond(404, "{}");
        assertThatThrownBy(() -> adapter.findByMarker(REPOSITORY, "<!-- marker -->", SINCE))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://api.github.example/repositories/42/issues?page=2",
                "https://api.github.com/issues?page= 2"
            })
    void shouldReturnUnknownWhenThePageLinkIsNoneOfGitHub(String next) {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        github.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("Link", "<" + next + ">; rel=\"next\"")
                .body("[]")
                .build());
        assertThatThrownBy(() -> adapter.findByMarker(REPOSITORY, "<!-- marker -->", SINCE))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
        assertThat(github.getRequestCount()).isEqualTo(2);
    }

    @Test
    void shouldReturnUnknownWhenMarkerPageIsMalformed() {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        respond(200, "{\"message\":\"not a page\"}");
        assertThatThrownBy(() -> adapter.findByMarker(REPOSITORY, "<!-- marker -->", SINCE))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldExcludePullRequestsAndCapOpenIssuesAcrossPages() throws Exception {
        installationToken();
        page("""
                [{"number":1,"title":"PR","pull_request":{}},{"number":2,"title":"Issue two"}]
                """, "/repositories/42/issues?page=2");
        respond(200, """
                [{"number":3,"title":"Issue three"},{"number":4,"title":"Issue four"}]
                """);
        assertThat(adapter.openIssues(REPOSITORY, 2))
                .containsExactly(
                        new ProductFeedbackIssues.OpenIssue(2, "Issue two"),
                        new ProductFeedbackIssues.OpenIssue(3, "Issue three"));
        assertRequest(
                "GET",
                "/repositories/42/issues?state=open&sort=updated&direction=desc&per_page=100",
                "installation-token");
        assertRequest("GET", "/repositories/42/issues?page=2", "installation-token");
    }

    @Test
    void shouldReturnNoneWhenPermissionIsNotFound() throws Exception {
        installationToken();
        respond(404, "{}");
        assertThat(adapter.permission(REPOSITORY, "reader")).isEqualTo("none");
        assertRequest("GET", "/repositories/42/collaborators/reader/permission", "installation-token");
    }

    @Test
    void shouldUsePermissionFieldWhenRoleNameDiffers() {
        installationToken();
        respond(200, "{\"permission\":\"read\",\"role_name\":\"maintain\"}");
        assertThat(adapter.permission(REPOSITORY, "reader")).isEqualTo("read");
    }

    @Test
    void shouldResolveRepositoryWithAppJwtAndInstallationToken() throws Exception {
        installationToken();
        respond(200, "{\"id\":7}");
        respond(200, "{\"id\":42,\"node_id\":\"R_repo\",\"full_name\":\"owner/repo\",\"private\":true}");
        assertThat(adapter.repository("owner/repo")).contains(REPOSITORY);
        assertRequest("GET", "/repos/owner/repo/installation", "app-jwt");
        assertRequest("GET", "/repos/owner/repo", "installation-token");
    }

    @Test
    void shouldReturnEmptyWhenFrozenRepositoryIsNotFound() {
        installationToken();
        respond(404, "{}");
        assertThat(adapter.isPrivate(REPOSITORY)).isEmpty();
    }

    @Test
    void shouldRejectVisibilityWhenRepositoryIdentityDiffers() {
        installationToken();
        respond(200, "{\"id\":99,\"node_id\":\"R_other\",\"private\":false}");
        assertThatThrownBy(() -> adapter.isPrivate(REPOSITORY)).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldOmitNullTypeAndUseFrozenRepositoryOnCreate() throws Exception {
        installationToken();
        respond(201, ISSUE);
        assertThat(adapter.create(REPOSITORY, "title", "body", null).number()).isEqualTo(12);
        RecordedRequest request = request();
        assertThat(request.getTarget()).isEqualTo("/repositories/42/issues");
        var payload = payload(request);
        assertThat(payload.path("title").asString()).isEqualTo("title");
        assertThat(payload.has("type")).isFalse();
    }

    @Test
    void shouldUsePatchForEditsAndClose() throws Exception {
        installationToken();
        respond(200, "{}");
        respond(200, "{}");
        adapter.edit(REPOSITORY, 12, "title", "replacement");
        adapter.close(REPOSITORY, 12, "not_planned");
        assertRequest("PATCH", "/repositories/42/issues/12", "installation-token");
        assertRequest("PATCH", "/repositories/42/issues/12", "installation-token");
    }

    /**
     * GitHub's reference lists 301 for "Update an issue". For "Get an issue" it says that a transferred issue gives it, and
     * its best practices say to repeat the request at the address in {@code location}.
     */
    @Test
    void shouldChangeATransferredIssueAtItsNewPlace() throws Exception {
        installationToken();
        moved("/repositories/99/issues/3");
        respond(200, "{}");
        moved("/repos/owner/moved.repo/issues/3");
        respond(200, "{}");

        adapter.edit(REPOSITORY, 12, "title", "replacement");
        adapter.close(REPOSITORY, 12, "not_planned");

        assertRequest("PATCH", "/repositories/42/issues/12", "installation-token");
        RecordedRequest edit = request();
        assertThat(edit.getMethod()).isEqualTo("PATCH");
        assertThat(edit.getTarget()).isEqualTo("/repositories/99/issues/3");
        assertThat(payload(edit).path("body").asString()).isEqualTo("replacement");
        assertRequest("PATCH", "/repositories/42/issues/12", "installation-token");
        RecordedRequest close = request();
        assertThat(close.getMethod()).isEqualTo("PATCH");
        assertThat(close.getTarget()).isEqualTo("/repos/owner/moved.repo/issues/3");
        assertThat(payload(close).path("state").asString()).isEqualTo("closed");
    }

    @Test
    void shouldRefuseWhenTheAppCannotReachTheNewPlaceOfAnIssue() {
        installationToken();
        moved("/repositories/99/issues/3");
        respond(404, "{}");

        assertThatThrownBy(() -> adapter.edit(REPOSITORY, 12, "title", "replacement"))
                .isInstanceOf(ProductFeedbackIssues.Refused.class);
    }

    @Test
    void shouldRefuseWhenTheNewPlaceRedirectsToo() {
        installationToken();
        moved("/repositories/99/issues/3");
        moved("/repositories/100/issues/1");

        assertThatThrownBy(() -> adapter.edit(REPOSITORY, 12, "title", "replacement"))
                .isInstanceOf(ProductFeedbackIssues.Refused.class);
        assertThat(github.getRequestCount()).isEqualTo(2);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
            strings = {
                "https://example.invalid/repositories/99/issues/3",
                "https://api.github.com.example.invalid/repositories/99/issues/3",
                "https://api.github.com@example.invalid/repositories/99/issues/3",
                "http://api.github.com/repositories/99/issues/3",
                "/repositories/99/issues/3",
                "https://api.github.com/repositories/99",
                "https://api.github.com/repositories/99/issues/3/comments",
            })
    void shouldRefuseAndSendNoTokenWhenTheNewPlaceIsNoIssueOfGitHub(@Nullable String location) {
        installationToken();
        moved(301, location);

        assertThatThrownBy(() -> adapter.edit(REPOSITORY, 12, "title", "replacement"))
                .isInstanceOf(ProductFeedbackIssues.Refused.class);
        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    /** What the App says about a report does not follow the issue to a repository that nobody chose for it. */
    @Test
    void shouldReturnUnknownWhenACommentOrANewIssueIsRedirected() {
        installationToken();
        moved("/repositories/99/issues/3/comments");
        moved("/repositories/99/issues");

        assertThatThrownBy(() -> adapter.comment(REPOSITORY, 12, "body"))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class)
                .hasMessageContaining("301");
        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class)
                .hasMessageContaining("301");
        assertThat(github.getRequestCount()).isEqualTo(2);
    }

    /** A temporary redirect does not say that the issue moved. */
    @Test
    void shouldNotFollowATemporaryRedirectOfAnIssue() {
        installationToken();
        moved(307, GitHubRestApi.BASE_URL + "/repositories/99/issues/3");

        assertThatThrownBy(() -> adapter.close(REPOSITORY, 12, "completed"))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    @Test
    void shouldAskSilentModeAgainBeforeTheWriteAtTheNewPlace() {
        installationToken();
        moved("/repositories/99/issues/3");
        var silent = new ArrayDeque<>(List.of(false, false, true));
        var held = new GitHubProductFeedbackIssues(calls, installations, EgressGuards.of(silent::remove, () -> false));

        assertThatThrownBy(() -> held.close(REPOSITORY, 7, "completed")).isInstanceOf(ProductFeedbackIssues.Held.class);

        assertThat(silent).isEmpty();
        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    @Test
    void shouldRejectForeignPaginationWithoutSendingToken() {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        github.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("Link", "<https://example.invalid/issues?page=2>; rel=\"next\"")
                .body("[]")
                .build());
        assertThatThrownBy(() -> adapter.findByMarker(REPOSITORY, "marker", SINCE))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
        assertThat(github.getRequestCount()).isEqualTo(2);
    }

    @Test
    void shouldReadAllIssueTypePages() throws Exception {
        installationToken();
        respond(200, """
                {"data":{"node":{"owner":{"__typename":"Organization","issueTypes":{
                  "nodes":[{"name":"Bug"}],"pageInfo":{"hasNextPage":true,"endCursor":"next"}
                }}}}}
                """);
        respond(200, """
                {"data":{"node":{"owner":{"__typename":"Organization","issueTypes":{
                  "nodes":[{"name":"Feature"}],"pageInfo":{"hasNextPage":false,"endCursor":null}
                }}}}}
                """);
        assertThat(adapter.issueTypes(REPOSITORY)).containsExactly("Bug", "Feature");
        assertRequest("POST", "/graphql", "installation-token");
        var payload = payload(request());
        assertThat(payload.path("variables").path("after").asString()).isEqualTo("next");
    }

    @Test
    void shouldReturnNoIssueTypesForUserOwner() {
        installationToken();
        respond(200, "{\"data\":{\"node\":{\"owner\":{\"__typename\":\"User\"}}}}");
        assertThat(adapter.issueTypes(REPOSITORY)).isEmpty();
    }

    @Test
    void shouldTransferToFrozenNodeId() throws Exception {
        installationToken();
        respond(200, """
                {"data":{"transferIssue":{"issue":{"number":15,"id":"I_issue","url":"https://github.com/owner/repo/issues/15",
                "repository":{"id":"R_repo"}}}}}
                """);
        assertThat(adapter.transfer(
                                new ProductFeedbackIssues.Issue(
                                        12, "I_issue", "https://github.com/owner/public/issues/12"),
                                REPOSITORY)
                        .number())
                .isEqualTo(15);
        var payload = payload(request());
        assertThat(payload.path("variables").path("repository").asString()).isEqualTo("R_repo");
    }

    @Test
    void shouldReadStatesAcrossInstallationsAndEveryCommentPage() throws Exception {
        installationToken();
        when(app.installationToken(eq(8L), any())).thenReturn("other-installation");
        respond(200, "{\"slug\":\"hephaestus\"}");
        respond(200, "[{\"id\":7},{\"id\":8}]");
        respond(200, """
                {"errors":[{"type":"NOT_FOUND","path":["nodes",0]}],"data":{"nodes":[null]}}
                """);
        respond(200, """
                {"data":{"nodes":[{"__typename":"Issue","id":"I_issue","state":"CLOSED","stateReason":"DUPLICATE",
                  "timelineItems":{"nodes":[{"__typename":"MarkedAsDuplicateEvent","canonical":{"id":"I_original"}}]},
                  "comments":{"nodes":[{"fullDatabaseId":"4294967296","author":{"login":"reader"},"body":"/publish",
                    "createdAt":"2026-10-30T00:00:00Z"}],"pageInfo":{"hasNextPage":true,"endCursor":"next"}}
                }]}}
                """);
        respond(200, """
                {"data":{"node":{"comments":{"nodes":[{"fullDatabaseId":"4294967297","author":{"login":"hephaestus[bot]"},
                "body":"Published","createdAt":"2026-10-30T00:01:00Z"}],"pageInfo":{"hasNextPage":false,"endCursor":null}}}}}
                """);

        var states = adapter.states(List.of("I_issue"));
        assertThat(states).hasSize(1);
        var state = states.getFirst();
        assertThat(state.open()).isFalse();
        assertThat(state.stateReason()).isEqualTo("duplicate");
        assertThat(state.duplicateOfNodeId()).isEqualTo("I_original");
        assertThat(state.comments())
                .extracting(ProductFeedbackIssues.Comment::id)
                .containsExactly(4294967296L, 4294967297L);
        assertThat(state.comments())
                .extracting(ProductFeedbackIssues.Comment::byApp)
                .containsExactly(false, true);
        assertRequest("GET", "/app", "app-jwt");
        assertRequest("GET", "/app/installations?per_page=100&page=1", "app-jwt");
        assertRequest("POST", "/graphql", "installation-token");
        assertRequest("POST", "/graphql", "other-installation");
        var payload = payload(request());
        assertThat(payload.path("variables").path("after").asString()).isEqualTo("next");
    }

    @Test
    void shouldBatchAtMostOneHundredStateNodeIdsAndOmitMissingIssues() throws Exception {
        installationToken();
        respond(200, "{\"slug\":\"hephaestus\"}");
        respond(200, "[{\"id\":7}]");
        respond(200, "{\"data\":{\"nodes\":[" + String.join(",", Collections.nCopies(100, "null")) + "]}}");
        respond(200, "{\"data\":{\"nodes\":[null]}}");
        var ids = IntStream.range(0, 101).mapToObj(index -> "I_" + index).toList();

        assertThat(adapter.states(ids)).isEmpty();
        request();
        request();
        var first = payload(request());
        var second = payload(request());
        assertThat(first.path("variables").path("ids").size()).isEqualTo(100);
        assertThat(second.path("variables").path("ids").size()).isEqualTo(1);
    }

    @Test
    void shouldKeepTheEncodedCursorOfTheNextPage() throws Exception {
        installationToken();
        page("[]", "/repositories/42/issues?after=Y3Vyc29y%3D%3D");
        respond(200, "[]");

        assertThat(adapter.openIssues(REPOSITORY, 2)).isEmpty();

        request();
        assertRequest("GET", "/repositories/42/issues?after=Y3Vyc29y%3D%3D", "installation-token");
    }

    @Test
    void shouldSendNothingForTheInstallationWhileItsLimitRuns() {
        installationToken();
        github.enqueue(new MockResponse.Builder()
                .code(403)
                .addHeader("Retry-After", "120")
                .body("{}")
                .build());
        assertThatThrownBy(() -> adapter.openIssues(REPOSITORY, 2))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at");

        assertThatThrownBy(() -> adapter.comment(REPOSITORY, 12, "body"))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at");

        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    static Stream<Named<Consumer<GitHubProductFeedbackIssues>>> writes() {
        return Stream.of(
                Named.of("REST", issues -> issues.comment(REPOSITORY, 7, "body")),
                Named.of(
                        "GraphQL",
                        issues -> issues.transfer(new ProductFeedbackIssues.Issue(7, "I_7", "url"), REPOSITORY)));
    }

    @ParameterizedTest
    @MethodSource("writes")
    void shouldAskSilentModeAgainJustBeforeTheWriteLeaves(Consumer<GitHubProductFeedbackIssues> write) {
        installationToken();
        var answers = new ArrayDeque<>(List.of(false, true));
        var held = new GitHubProductFeedbackIssues(calls, installations, EgressGuards.of(answers::remove, () -> false));

        assertThatThrownBy(() -> write.accept(held)).isInstanceOf(ProductFeedbackIssues.Held.class);

        assertThat(answers).isEmpty();
        assertThat(github.getRequestCount()).isZero();
    }

    @Test
    void shouldTellAGoneInstallationFromAMissingRepository() {
        when(app.installationToken(eq(7L), any())).thenThrow(new InstallationNotFoundException(7));

        assertThat(adapter.isPrivate(REPOSITORY)).isEmpty();
        assertThatThrownBy(() -> adapter.permission(REPOSITORY, "reader"))
                .isInstanceOf(ProductFeedbackIssues.Refused.class)
                .hasMessageContaining("installation is unavailable");
    }

    @Test
    void shouldFindNothingAndRefuseWhileGitHubSuspendsTheInstallation() {
        var refusal = WebClientResponseException.create(
                403, "Forbidden", new HttpHeaders(), new byte[0], StandardCharsets.UTF_8);
        when(app.installationToken(eq(7L), any())).thenThrow(new InstallationSuspendedException(7, refusal));

        assertThat(adapter.isPrivate(REPOSITORY)).isEmpty();
        assertThatThrownBy(() -> adapter.permission(REPOSITORY, "reader"))
                .isInstanceOf(ProductFeedbackIssues.Refused.class);
        assertThat(github.getRequestCount()).isZero();
    }

    @Test
    void shouldCarryTheLimitOfAGraphQlAnswerOverToTheNextCall() {
        installationToken();
        github.enqueue(new MockResponse.Builder()
                .code(403)
                .addHeader("Retry-After", "120")
                .body("{}")
                .build());
        assertThatThrownBy(() -> adapter.issueTypes(REPOSITORY))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at");

        assertThatThrownBy(() -> adapter.transfer(new ProductFeedbackIssues.Issue(1, "I_issue", "url"), REPOSITORY))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at");

        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    @Test
    void shouldSendATransferOnceWhenGitHubGivesNoAnswer() {
        installationToken();
        respond(502, "{}");

        assertThatThrownBy(() -> adapter.transfer(new ProductFeedbackIssues.Issue(1, "I_issue", "url"), REPOSITORY))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class)
                .hasMessageContaining("502");

        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    @Test
    void shouldRefuseWhenGraphQlForbidsTheTransfer() {
        installationToken();
        respond(
                200,
                "{\"errors\":[{\"type\":\"FORBIDDEN\",\"message\":\"private text\"}],\"data\":{\"transferIssue\":null}}");

        assertThatThrownBy(() -> adapter.transfer(new ProductFeedbackIssues.Issue(1, "I_issue", "url"), REPOSITORY))
                .isInstanceOf(ProductFeedbackIssues.Refused.class)
                .hasMessageNotContaining("private text");
    }

    @Test
    void shouldBeLimitedWhenGraphQlNamesALimit() {
        installationToken();
        respond(200, "{\"errors\":[{\"type\":\"RATE_LIMITED\",\"message\":\"private text\"}]}");
        assertThatThrownBy(() -> adapter.transfer(new ProductFeedbackIssues.Issue(1, "I_issue", "url"), REPOSITORY))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageNotContaining("private text")
                .satisfies(limited -> assertThat(limitOf(limited)).isAfter(Instant.now()));
    }

    @Test
    void shouldBeLimitedWhenGitHubLimitsTheMint() {
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "60");
        var rateLimit =
                WebClientResponseException.create(403, "Forbidden", headers, new byte[0], StandardCharsets.UTF_8);
        when(app.installationToken(eq(7L), any())).thenThrow(new InstallationSuspendedException(7, rateLimit));

        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at")
                .satisfies(limited -> assertThat(limitOf(limited)).isAfter(Instant.now()));
        assertThat(github.getRequestCount()).isZero();
    }

    /** GitHub names a secondary limit only in the body, so the headers of the refusal behind it look like a real one. */
    @Test
    void shouldBeLimitedUntilTheKnownTimeWhenGitHubLimitsTheAppWithoutAHeader() {
        Instant until = Instant.parse("2026-10-31T00:00:00Z");
        var limit = new ProviderReply.ThrottleException(until);
        limit.initCause(WebClientResponseException.create(
                403, "Forbidden", new HttpHeaders(), new byte[0], StandardCharsets.UTF_8));
        when(app.installationToken(eq(7L), any())).thenThrow(limit);

        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Limited.class)
                .hasMessageContaining("Retry at " + until)
                .satisfies(limited -> assertThat(limitOf(limited)).isEqualTo(until));
        assertThat(github.getRequestCount()).isZero();
    }

    @Test
    void shouldReturnUnknownWithoutRetryWhenWriteResponseIsDropped() {
        installationToken();
        github.enqueue(new MockResponse.Builder()
                .code(201)
                .addHeader("Content-Type", "application/json")
                .body(ISSUE)
                .onResponseBody(new SocketEffect.CloseSocket())
                .build());

        assertThatThrownBy(() -> adapter.create(REPOSITORY, "title", "body", null))
                .isInstanceOf(ProductFeedbackIssues.Unknown.class);
        assertThat(github.getRequestCount()).isEqualTo(1);
    }

    /** The time that the action executor reads. */
    private static @Nullable Instant limitOf(Throwable limited) {
        var limit = ProviderReply.causeOf(limited, ProviderReply.ThrottleException.class);
        return limit == null ? null : limit.until();
    }

    private void installationToken() {
        when(app.installationToken(eq(7L), any())).thenReturn("installation-token");
    }

    private void respond(int status, String body) {
        github.enqueue(new MockResponse.Builder()
                .code(status)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
    }

    private void moved(String path) {
        moved(301, GitHubRestApi.BASE_URL + path);
    }

    private void moved(int status, @Nullable String location) {
        var answer = new MockResponse.Builder()
                .code(status)
                .addHeader("Content-Type", "application/json")
                .body("{}");
        if (location != null) answer.addHeader("Location", location);
        github.enqueue(answer.build());
    }

    private void page(String body, String next) {
        github.enqueue(new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader(
                        "Link",
                        "<" + GitHubRestApi.BASE_URL + next + ">; rel=\"next\", <" + GitHubRestApi.BASE_URL + next
                                + ">; rel=\"last\"")
                .body(body)
                .build());
    }

    private static JsonNode payload(RecordedRequest request) {
        var body = request.getBody();
        if (body == null) throw new AssertionError("Expected a GitHub request body");
        return JsonMapper.builder().build().readTree(body.utf8());
    }

    private RecordedRequest request() throws InterruptedException {
        RecordedRequest request = github.takeRequest(5, TimeUnit.SECONDS);
        if (request == null) throw new AssertionError("Expected a GitHub request");
        return request;
    }

    private void assertRequest(String method, String target, String token) throws InterruptedException {
        RecordedRequest request = request();
        assertThat(request.getMethod()).isEqualTo(method);
        assertThat(request.getTarget()).isEqualTo(target);
        assertThat(request.getHeaders().get("Authorization")).isEqualTo("Bearer " + token);
    }
}
