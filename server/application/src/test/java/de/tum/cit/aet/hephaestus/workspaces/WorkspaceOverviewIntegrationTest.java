package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.RunScope;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceOverviewIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient client;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private Clock clock;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void listsParticipantsWithoutConversationKeysAndExcludesOtherWorkspaces() {
        var owner = persistUser("turn-owner");
        var target = createWorkspace("turn-target", "Target", "turn-target", AccountType.ORG, owner);
        var other = createWorkspace("turn-other", "Other", "turn-other", AccountType.ORG, owner);
        transactions.executeWithoutResult(status -> {
            var conversation = UUID.randomUUID();
            var run = runs.enqueue(
                    target.getId(),
                    AgentRunKind.TURN,
                    AgentRunBand.INTERACTIVE,
                    "conversation:" + conversation,
                    Duration.ofMinutes(3));
            jdbc.update(
                    "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,now(),now())",
                    conversation,
                    target.getId(),
                    accountId(owner));
            jdbc.update("""
                INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,run_id,created_at)
                VALUES (?,?,?,?,'request-1','QUEUED','APP',?,now())
                """, UUID.randomUUID(), target.getId(), conversation, accountId(owner), run.id());
            jdbc.update("""
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,created_at)
                VALUES (?,?,?,?,1,'ANSWER','APP','Private answer about the assignment',now())
                """, UUID.randomUUID(), target.getId(), conversation, accountId(owner));
            runs.enqueue(
                    target.getId(),
                    AgentRunKind.TURN,
                    AgentRunBand.INTERACTIVE,
                    "conversation:third",
                    Duration.ofMinutes(3));
            runs.enqueue(
                    other.getId(),
                    AgentRunKind.TURN,
                    AgentRunBand.INTERACTIVE,
                    "conversation:second",
                    Duration.ofMinutes(3));
        });
        client.get()
                .uri("/workspaces/turn-target/overview")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.hasRuns")
                .isEqualTo(true);
        var name = jdbc.queryForObject("SELECT display_name FROM account WHERE id=?", String.class, accountId(owner));
        client.get()
                .uri("/workspaces/turn-target/overview/mentoring?allTime=true")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.calibration")
                .doesNotExist()
                .jsonPath("$.testDays.length()")
                .isEqualTo(0)
                .jsonPath("$.knownParticipants")
                .isEqualTo(1)
                .jsonPath("$.turns")
                .isEqualTo(2)
                .jsonPath("$.days[0].state")
                .isEqualTo("QUEUED")
                .jsonPath("$.days[0].amount")
                .isEqualTo(2)
                .jsonPath("$.active.length()")
                .isEqualTo(2)
                .jsonPath("$.active[0].operation")
                .isEqualTo("TURN")
                .jsonPath("$.active[0].attempt")
                .isEqualTo(1)
                .jsonPath("$.active[0].state")
                .isEqualTo("QUEUED")
                .jsonPath("$.active[*].participant")
                .isEqualTo(List.of(Objects.requireNonNull(name)))
                .jsonPath("$.active[*].conversationId")
                .isEmpty()
                .jsonPath("$.active[*].subject")
                .isEmpty();
        var log = "/workspaces/turn-target/overview/mentoring/runs?allTime=true";
        var body = client.get()
                .uri(log + "&source=MESSAGE&status=QUEUED&size=1")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2)
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].status")
                .isEqualTo("QUEUED")
                .returnResult()
                .getResponseBody();
        assertThat(new String(Objects.requireNonNull(body), StandardCharsets.UTF_8))
                .doesNotContain("conversation", "request-1", "Private answer", "subject");
        var allRuns = client.get()
                .uri(log)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].participant")
                .isEqualTo(List.of(Objects.requireNonNull(name)))
                .jsonPath("$.content[*].text")
                .isEmpty()
                .jsonPath("$.content[*].conversationId")
                .isEmpty()
                .jsonPath("$.content[*].requestId")
                .isEmpty()
                .returnResult()
                .getResponseBody();
        assertThat(new String(Objects.requireNonNull(allRuns), StandardCharsets.UTF_8))
                .doesNotContain("conversation", "request-1", "Private answer", "subject");
        for (var invalid : List.of("&status=NO_SUCH_STATE", "&source=OTHER", "&page=-1", "&size=101")) {
            client.get()
                    .uri(log + invalid)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                    .exchange()
                    .expectStatus()
                    .isBadRequest();
        }
        for (var filter : List.of("&status=DEADLINE", "&source=REVIEW")) {
            client.get()
                    .uri(log + filter)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(0);
        }
    }

    @Test
    void groupsMentoringRunsByTheirUtcHour() {
        var owner = persistUser("hourly-owner");
        var target = createWorkspace("hourly-target", "Target", "hourly-target", AccountType.ORG, owner);
        jdbc.update("""
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, created_at)
                VALUES (gen_random_uuid(), ?, 'TURN', 'INTERACTIVE', 'conversation:past', '2026-03-10T12:15:00Z')
                """, target.getId());
        client.get()
                .uri(
                        "/workspaces/hourly-target/overview/mentoring?hourly=true&from=2026-03-10T00:00:00Z&to=2026-03-11T00:00:00Z")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.days[0].day")
                .isEqualTo("2026-03-10T12:00:00Z")
                .jsonPath("$.days[0].amount")
                .isEqualTo(1);
    }

    @Test
    void preparingFeedbackCountsAsOneRunningReviewAndNoMentoringRun() {
        var scenario = reviews.scenario();
        var result =
                reviews.result(scenario, ResultOutcome.MET, clock.instant().minusSeconds(60), ReviewStatus.RUNNING);
        RuntimeJobTestData.composition(jdbc, result.getWorkspaceId(), result.getReviewId());
        var workspace = "/workspaces/" + scenario.workspace().getWorkspaceSlug();
        var token = ReviewIntegrationData.memberToken(scenario);
        client.get()
                .uri(workspace + "/practices/reviews/queue?profile=true")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.running")
                .isEqualTo(1);
        client.get()
                .uri(workspace + "/practices/reviews/overview?allTime=true&liveOnly=true")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews.running")
                .isEqualTo(1);
        client.get()
                .uri(workspace + "/overview/mentoring?allTime=true")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.active")
                .isEmpty()
                .jsonPath("$.days.length()")
                .isEqualTo(1)
                .jsonPath("$.days[0].state")
                .isEqualTo("LEASED")
                .jsonPath("$.days[0].operation")
                .isEqualTo("REVIEW");
    }

    @Test
    void feedbackRunNamesOnlyPeopleInTheReviewedRole() {
        var scenario = reviews.scenario();
        var result = reviews.operationalResult(
                scenario, ResultOutcome.MET, clock.instant().minusSeconds(60));
        var workspace = result.getWorkspaceId();
        var review = result.getReviewId();
        reviews.freeze(workspace, review, accountId(persistUser("other-reviewer")), AboutRole.REVIEWER);
        var run = Objects.requireNonNull(transactions.execute(status -> runs.enqueueServer(
                new RunScope.Workspace(workspace),
                AgentRunKind.FEEDBACK,
                AgentRunBand.BATCH,
                "feedback:" + review,
                clock.instant().plusSeconds(180))));
        jdbc.update("""
                INSERT INTO llm_usage_event(id,workspace_id,run_id,lease_epoch,job_type,source_type,source_id,
                    review_id,model_kind,started_at,occurred_at)
                VALUES (gen_random_uuid(),?,?,1,'PRACTICE_REVIEW','REVIEW_JOB',gen_random_uuid(),?,'CHAT',now(),now())
                """, workspace, run.id(), review);

        client.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug()
                        + "/overview/mentoring/runs?allTime=true&source=REVIEW")
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(review.toString())
                .jsonPath("$.content[0].participant")
                .isEqualTo(scenario.account().getDisplayName());
    }

    @Test
    void firstReviewIncludesAnotherMembersWork() {
        var scenario = reviews.scenario();
        var admin = persistUser("overview-second-admin");
        workspaceMembershipService.createMembership(
                scenario.workspace(), accountId(admin), Membership.WorkspaceRole.ADMIN);
        reviews.operationalResult(scenario, ResultOutcome.MET, clock.instant().minusSeconds(120));

        client.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/overview")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.firstReviewAvailable")
                .isEqualTo(true);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/overview",
                "/overview/mentoring",
                "/overview/mentoring/runs",
                "/practice-trials/comparisons/active",
                "/llm/usage/period",
                "/overview/attention",
                "/practices/reviews/overview",
                "/practices/reviews/queue",
                "/practices/reviews/timing",
                "/connections/catalog",
                "/llm/usage",
                "/notices"
            })
    void refusesMembersAndAdminsFromOtherWorkspaces(String path) {
        var owner = persistUser("overview-owner");
        var member = persistUser("overview-member");
        var otherOwner = persistUser("overview-other-owner");
        var target = createWorkspace("overview-target", "Overview target", "target", AccountType.ORG, owner);
        createWorkspace("overview-other", "Overview other", "other", AccountType.ORG, otherOwner);
        workspaceMembershipService.createMembership(target, accountId(member), Membership.WorkspaceRole.MEMBER);

        client.get()
                .uri("/workspaces/overview-target" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(member)))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.get()
                .uri("/workspaces/overview-target" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(otherOwner)))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        var response = client.get()
                .uri("/workspaces/overview-target" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk();
        if (path.equals("/overview")) {
            response.expectBody()
                    .jsonPath("$.commentDelivery.failed")
                    .isEqualTo(false)
                    .jsonPath("$.commentDelivery.unconfirmed")
                    .isEqualTo(false)
                    .jsonPath("$.hasRuns")
                    .isEqualTo(false)
                    .jsonPath("$.firstReviewAvailable")
                    .isEqualTo(false);
        } else {
            response.expectBody(Void.class);
        }
    }
}
