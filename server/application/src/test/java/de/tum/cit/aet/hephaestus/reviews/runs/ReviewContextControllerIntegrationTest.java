package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewContextControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    SyncTargetProvider syncTargets;

    @Autowired
    AccountRepository accounts;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate fixtureRows;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/files", "?tab=checks", "/files?tab=checks#diff"})
    void shouldResolveGitHubPullRequestWhenAddressShowsATabOrQuery(String suffix) {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        assertLookup(lookup.url(item) + suffix, item);
    }

    @ParameterizedTest
    @ValueSource(strings = {"issues", "work_items"})
    void shouldResolveGitLabIssueWhenAddressUsesAnIssueOrWorkItemRoute(String route) {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITLAB, false);
        assertLookup(lookup.url(item).replace("/issues/", "/" + route + "/"), item);
    }

    @Test
    void shouldResolveGitLabMergeRequestWhenAddressShowsDiffs() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITLAB, true);
        assertLookup(lookup.url(item) + "/diffs", item);
    }

    @Test
    void shouldResolveAMirroredGitLabMergeRequestWhenTheNormalSyncReconcilesItsMonitor() {
        var mirrored = lookup.mirror(scenario.workspace(), IdentityProviderType.GITLAB, true);
        context(mirrored.url()).expectStatus().isNotFound().expectBody(Void.class);

        OrganizationJobs.workspace(scenario.workspace().getId())
                .run(() -> syncTargets.reconcileSyncTargetIdentity(
                        mirrored.connectedId(),
                        mirrored.work().place().nativeId(),
                        mirrored.work().place().path()));

        context(mirrored.url() + "/diffs")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.kind")
                .isEqualTo("gitlab.merge_request");
    }

    @Test
    void shouldResolveAnAddressOnlyThroughAConnectionOfThisWorkspaceThatStillReadsTheRepository() {
        var workspace = scenario.workspace();
        var mirrored = lookup.mirror(workspace, IdentityProviderType.GITHUB, true);
        // The sync of each connection records that it reads the work.
        lookup.register(workspace, mirrored);
        var sibling = lookup.monitorToo(workspace, IdentityProviderType.GITHUB, mirrored);
        var elsewhere =
                lookup.monitorToo(data.inAnotherWorkspace(scenario).workspace(), IdentityProviderType.GITHUB, mirrored);
        String path = "/practices/review-context?url=" + mirrored.url() + "&source=";

        // Both connections read the repository, and the work is one item.
        assertLookup(mirrored.url(), sibling);
        get(path + mirrored.connectionId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(sibling.itemId()));
        get(path + elsewhere.connectionId()).expectStatus().isNotFound();

        // The end of a connection's reading withdraws its copy of the repository with the work, and the repository
        // goes.
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            var repository = mirrored.work().place().select(workspace.getId(), mirrored.connectionId());
            assertThat(WorkFixtures.withdraw(workspace.getId(), mirrored.connectionId(), repository.itemId()))
                    .isTrue();
            assertThat(fixtureRows.update("DELETE FROM github.connected_repository WHERE id=?", mirrored.connectedId()))
                    .isOne();
        });

        get(path + mirrored.connectionId()).expectStatus().isNotFound();
        assertLookup(mirrored.url(), sibling);
    }

    @Test
    void shouldAnswerAsForUnknownWorkWhenTheOnlyConnectionThatReadsTheWorkDoesNotShowItToThePerson() {
        var workspace = scenario.workspace();
        var mirrored = lookup.mirror(workspace, IdentityProviderType.GITHUB, true);
        var item = lookup.monitorToo(workspace, IdentityProviderType.GITHUB, mirrored);
        String member = "mock-jwt-member-" + data.member(workspace.getId()).getId();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> assertThat(fixtureRows.update(
                                "DELETE FROM github.connected_repository WHERE id=?", mirrored.connectedId()))
                        .isOne());
        context(workspace.getWorkspaceSlug(), mirrored.url(), member)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(item.itemId()));

        OrganizationJobs.workspace(workspace.getId())
                .run(() -> assertThat(fixtureRows.update("""
                        UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                            proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,
                            public_observation_at=NULL WHERE workspace_id=? AND connection_id=?
                        """, workspace.getId(), item.connectionId()))
                        .isOne());

        var hidden = problem(workspace.getWorkspaceSlug(), mirrored.url(), member);
        assertThat(hidden.getStatus()).isEqualTo(404);
        assertThat(hidden)
                .as("the answer does not say that the work exists")
                .isEqualTo(problem(workspace.getWorkspaceSlug(), mirrored.url() + "99", member));
    }

    private ProblemDetail problem(String workspace, String url, String token) {
        var problem = Objects.requireNonNull(context(workspace, url, token)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
        // Each request has its own ID. All other parts of two answers must be equal.
        assertThat(Objects.requireNonNull(problem.getProperties()).remove("requestId"))
                .isNotNull();
        return problem;
    }

    @ParameterizedTest
    @ValueSource(strings = {"problems='{\"PROVIDER_SUSPENDED\":{\"revision\":1}}'", "paused_at=now()"})
    void shouldGiveTheSameAnswerForKnownAndUnknownWorkWhileTheToolIsAway(String away) {
        var workspace = scenario.workspace();
        var item = lookup.work(workspace, IdentityProviderType.GITHUB, true);
        String known = lookup.url(item);
        String member = "mock-jwt-member-" + data.member(workspace.getId()).getId();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> assertThat(fixtureRows.update(
                                "UPDATE connection SET " + away + " WHERE id=?", item.connectionId()))
                        .isOne());

        for (var token : List.of(ReviewIntegrationData.memberToken(scenario), member)) {
            var answer = problem(workspace.getWorkspaceSlug(), known, token);
            assertThat(answer.getStatus()).isEqualTo(503);
            assertThat(answer)
                    .as("the answer does not say that the work exists")
                    .isEqualTo(problem(workspace.getWorkspaceSlug(), known + "99", token));
            assertThat(problem(workspace.getWorkspaceSlug(), "https://github.example.test/o/p/pull/1", token)
                            .getStatus())
                    .as("no connection that is away owns this address")
                    .isEqualTo(404);
        }
    }

    @Test
    void shouldRejectInvalidSourceKeys() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        String path = "/practices/review-context?url=" + lookup.url(item) + "&source=";
        get(path).expectStatus().isBadRequest();
        get(path + "x".repeat(65)).expectStatus().isBadRequest();
        get(path + "unknown").expectStatus().isNotFound();
    }

    @Test
    void shouldGiveNoRefusalLabelWhenTheCallerMayRequestAReview() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);

        context(lookup.url(item))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.requestAllowed")
                .isEqualTo(true)
                .jsonPath("$.reasonLabel")
                .doesNotExist();
    }

    @Test
    void shouldLabelTheRefusalWhenTheCallerIsNeitherAHolderOfTheWorkNorAnAdmin() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        var member = data.member(scenario.workspace().getId());

        context(scenario.workspace().getWorkspaceSlug(), lookup.url(item), "mock-jwt-member-" + member.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.requestAllowed")
                .isEqualTo(false)
                .jsonPath("$.reasonLabel.code")
                .isEqualTo("review-context.request-not-allowed")
                .jsonPath("$.reasonLabel.text")
                .isEqualTo(
                        "Only the author or an assignee, or a workspace admin, can request this review, and only while Hephaestus can read the work.")
                .jsonPath("$.reasonDescription")
                .isEqualTo(
                        "Only the author or an assignee, or a workspace admin, can request this review, and only while Hephaestus can read the work.");
    }

    @Test
    void shouldRejectAnAddressWhenOriginDiffersFromTheConnection() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        context(lookup.url(item).replace("https://github.com", "https://github.com.example.test"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private void assertLookup(String url, ItemRef item) {
        context(url)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(item.itemId()))
                .jsonPath("$.item.kind")
                .isEqualTo(item.kind().value());
    }

    /**
     * The review details are staff reads of personal records. The owner may open them. An instance admin who entered by
     * elevation may not, so the extension offers no link to them.
     */
    @Test
    void shouldOfferTheReviewDetailsOnlyToAWorkspaceAdminByMembership() {
        var address = lookup.url(lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true));
        long instanceAdmin =
                Objects.requireNonNull(accounts.save(AccountFixtures.instanceAdmin("Elevated instance admin"))
                        .getId());
        long workspaceId = scenario.workspace().getId();
        OrganizationJobs.workspace(workspaceId).run(() -> fixtureRows.update("""
                INSERT INTO emergency_access(workspace_id,instance_admin_id,reason,started_at,expires_at)
                VALUES (?,?,'Check access',now(),now()+interval '1 hour')
                """, workspaceId, instanceAdmin));

        context(address)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.canInspectReviewDetails")
                .isEqualTo(true);
        context("~" + scenario.workspace().getId(), address, "mock-jwt-verified-admin-" + instanceAdmin)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.canInspectReviewDetails")
                .isEqualTo(false);
    }

    private WebTestClient.ResponseSpec context(String url) {
        return context(scenario.workspace().getWorkspaceSlug(), url, ReviewIntegrationData.memberToken(scenario));
    }

    private WebTestClient.ResponseSpec context(String workspace, String url, String token) {
        return http.get()
                .uri(b -> b.path("/workspaces/" + workspace + "/practices/review-context")
                        .queryParam("url", url)
                        .build())
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    @Test
    void absoluteHttpsAddressIsRequired() {
        for (String url : List.of("/relative", "http://example.test/item", "https://user@example.test/item"))
            http.get()
                    .uri(b -> b.path(root() + "/practices/review-context")
                            .queryParam("url", url)
                            .build())
                    .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
    }

    @Test
    void anUnknownConnectedPageDoesNotResolveByItsName() {
        http.get()
                .uri(b -> b.path(root() + "/practices/review-context")
                        .queryParam("url", "https://github.com/unknown/project/pull/1")
                        .build())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void lookupRequiresAuthentication() {
        http.get()
                .uri(b -> b.path(root() + "/practices/review-context")
                        .queryParam("url", "https://github.com/owner/project/pull/1")
                        .build())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }
}
