package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmDataOperator;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.context.evidence.host.dto.HostCapturedVersionDTO;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeState;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient;
import de.tum.cit.aet.hephaestus.reviews.requests.host.dto.HostBoardReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.host.AbstractHostSessionIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A submitted version whose time ends (ADR 0165), or whose workspace is deleted, while a run reviews it. Every write of a
 * run goes through its authority.
 */
class EndedVersionRunIntegrationTest extends AbstractHostSessionIntegrationTest {
    @Autowired
    private RunAuthority authority;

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
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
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
                        new PracticeKind("design"),
                        DefinitionTestFixtures.capturedBoard(),
                        null,
                        0,
                        scenario.account().getId(),
                        PracticeState.ACTIVE,
                        false))));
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
        int settled = authority.settle(binding, review -> stored.incrementAndGet());
        assertThat(settled).as("the bill of a call that was already open").isEqualTo(2);
    }

    /** The deletion does not wait for the run. The runtime answers the command by ending the run, or by never starting it. */
    @Test
    void shouldEndTheQueuedRunAndStoreNothingMoreOfItWhenItsWorkspaceIsDeleted() {
        var review = requested(submitted());
        var run = run(review);
        var stored = new AtomicInteger();
        authority.held(workspaceId, run, held -> {
            held.active();
            return stored.incrementAndGet();
        });
        assertThat(stored).as("the run may write").hasValue(1);

        purgeIdle(lifecycle, workspace.getWorkspaceSlug());

        assertThat(events.of(RuntimeControls.Command.class, RuntimeControls.Command::runId, run))
                .containsExactly(new RuntimeControls.Command(workspaceId, review, run, "BOARD", 1, true));
        assertThatThrownBy(() -> authority.held(workspaceId, run, held -> stored.incrementAndGet()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("denied");
        assertThat(stored).as("the workspace is deleted").hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheChargeWithoutTheDeletedReview(
            boolean deleteFirst,
            @Autowired MeetingTransactions meetings,
            @Autowired ReviewRequestTransactions writes,
            @Autowired @Qualifier("practicesWorkspacePurgeAdapter") WorkspacePurgeContributor purge,
            @Autowired LlmUsageRecorder usage) {
        var review = requested(submitted());
        var run = run(review);
        open(usage, run, 1);
        // Start at the review purge step so that the workspace lock cannot hide a missing review lock.
        var deletion = Tx.stopping(
                () -> writes.writeOfWorkspace(workspaceId, () -> {
                    purge.deleteWorkspaceData(workspaceId);
                    return true;
                }),
                "SELECT id FROM review WHERE workspace_id=");
        var opening = Tx.stopping(() -> open(usage, run, 2), "INSERT INTO llm_usage_event (");
        if (deleteFirst) {
            var result = meetings.meet(deletion, Tx.running(() -> {
                assertThatThrownBy(opening.work()::get).isInstanceOf(NoSuchElementException.class);
                return true;
            }));
            assertThat(result.secondWaited()).isTrue();
        } else {
            var result = meetings.meet(opening, Tx.running(deletion.work()));
            assertThat(result.secondWaited()).isTrue();
        }

        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id=? AND id=?", Long.class, workspaceId, review))
                .isZero();
        assertThat(owner.queryForList("""
                SELECT review_id IS NULL AND call_state='SETTLED' AND cost_bound_usd=0.25
                FROM llm_usage_event WHERE workspace_id=? AND source_id=?
                """, Boolean.class, workspaceId, run))
                .hasSize(deleteFirst ? 1 : 2)
                .containsOnly(true);
    }

    private UUID open(LlmUsageRecorder usage, UUID run, int attempt) {
        return authority.held(workspaceId, run, held -> {
            held.active();
            return usage.open(new LlmUsageEvent.OpenCall(
                    workspaceId,
                    "RUNTIME_REVIEW",
                    UsageSourceType.REVIEW_JOB,
                    run,
                    attempt,
                    held.review().getId(),
                    ModelKind.CHAT,
                    null,
                    "test-model",
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            null,
                            null,
                            BigDecimal.ONE,
                            BigDecimal.ONE,
                            null,
                            null),
                    new BigDecimal("0.25"),
                    null));
        });
    }

    /** The run that the request stored: this server has a runtime. */
    private UUID run(UUID reviewId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT run_id FROM review_assignment WHERE workspace_id=? AND review_id=?",
                        UUID.class,
                        workspaceId,
                        reviewId));
    }

    private UUID submitted() {
        var document = BoardStorageData.document("Return the cup").getBytes(StandardCharsets.UTF_8);
        return post(
                        "/submissions",
                        Map.of(
                                "requestKey", UUID.randomUUID(),
                                "extent", "WHOLE_PAGE",
                                "kind", "figma.board",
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
