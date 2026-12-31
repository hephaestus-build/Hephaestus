package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.host.dto.HostBoardReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.work.host.dto.HostCapturedVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.host.HostSessionClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/** A submitted version whose time ends while a run reviews it (ADR 0165). Every write of a run goes through its authority. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class EndedVersionRunIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private RunAuthority authority;

    @Autowired
    private ReviewRunRepository runs;

    @Autowired
    private ReviewTargetRepository targets;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewRequestTransactions writes;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private Workspace workspace;
    private long workspaceId;
    private Practice practice;
    private String token;

    @BeforeEach
    void setUp() {
        var scenario = data.scenario();
        workspace = scenario.workspace();
        workspaceId = Objects.requireNonNull(workspace.getId());
        boards.takesBoardReviews(workspace, true);
        AdmittedReviewJobFixtures.declaredReviewBinding(
                workspace, LlmDataOperator.PROVIDER, connections, models, bindings);
        practice = Objects.requireNonNull(
                transactions.execute(status -> practiceVersions.create(new PracticeVersionService.NewPractice(
                        workspaceId,
                        "ended-version",
                        new ItemKind(ItemKind.CAPTURED_BOARD),
                        DefinitionTestFixtures.capturedBoard(),
                        null,
                        0,
                        scenario.account().getId(),
                        PracticeState.ACTIVE,
                        null))));
        var host = new HostSessionClient(http, cookieName);
        var cookie = host.signIn("board-asker");
        long asker = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(workspace, asker, WorkspaceRole.MEMBER);
        jdbc.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", asker);
        token = host.pair(cookie).accessToken();
    }

    @Test
    void shouldStoreNothingMoreOfARunOnceItsSubmittedVersionEndedButStillSettleItsCalls() {
        var version = submitted();
        var run = run(requested(version));
        var stored = new AtomicInteger();
        var binding = authority.held(workspaceId, run, held -> {
            held.active();
            stored.incrementAndGet();
            return held.binding();
        });
        assertThat(stored).as("the version is available").hasValue(1);

        boards.expire(version);

        assertThatThrownBy(() -> authority.held(workspaceId, run, held -> stored.incrementAndGet()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("gone");
        assertThat(stored).as("the version ended").hasValue(1);
        assertThat(authority.settle(binding, review -> stored.incrementAndGet()))
                .as("the bill of a call that was already open")
                .isEqualTo(2);
    }

    /** An open run of the review with one target, as the selection of a server with a runtime stores it. */
    private UUID run(UUID reviewId) {
        return writes.writeOfWorkspace(workspaceId, () -> {
            var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
            var run = runs.save(new ReviewRun(
                    workspaceId,
                    reviewId,
                    JsonNodeFactory.instance.objectNode(),
                    JsonNodeFactory.instance.arrayNode(),
                    null,
                    Instant.now()));
            targets.save(new ReviewTarget(
                    run,
                    Objects.requireNonNull(practice.getId()),
                    Objects.requireNonNull(practice.getCurrentVersion().getId()),
                    review.getItemId(),
                    null,
                    null));
            return run.getRunId();
        });
    }

    private UUID submitted() {
        var document = BoardStorageData.document("Return the cup").getBytes(StandardCharsets.UTF_8);
        return post(
                        "/submissions",
                        Map.of(
                                "requestKey", UUID.randomUUID(),
                                "extent", "WHOLE_PAGE",
                                "kind", "design.board",
                                "normalizer", "figma-selection/1",
                                "document", Base64.getEncoder().encodeToString(document),
                                "title", "Cups",
                                "sourceKey", UUID.randomUUID()),
                        HostCapturedVersionDTO.class)
                .versionId();
    }

    private UUID requested(UUID version) {
        return post(
                        "/reviews",
                        Map.of("versionId", version, "practiceIds", List.of(practice.getId())),
                        HostBoardReviewStartedDTO.class)
                .reviewId();
    }

    private <T> T post(String operation, Map<String, Object> body, Class<T> type) {
        return Objects.requireNonNull(http.post()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/host" + operation)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }
}
