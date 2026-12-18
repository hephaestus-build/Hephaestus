package de.tum.cit.aet.hephaestus.reviews.project;

import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.problem;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.stable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.HostObservationCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.HostReviewObservationDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamReviewRequests;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmittedVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectRows;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSessionDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupService;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * An editor host asks for the review of its team project's version and reads the team's reviews, under the workspace of
 * the team (ADR 0175). The request and the read go through the same ports as the team's review page, whose own tests
 * hold every refusal: these cases hold what the host route adds, and that the refusals pass through.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostReviewControllerIntegrationTest extends RealAuthIntegrationTest {

    private static final Instant JOINED = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant RECORDED = JOINED.plusSeconds(86_400);
    private static final String LABEL = "Who returns the mugs";
    private static final String TITLE = "Mugs";

    @Autowired
    private WebTestClient http;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private AuthProperties auth;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private TeamReviewSetupService setups;

    @Autowired
    private TeamReviewRequests teamReviewRequests;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    private TeamProjectRows rows;
    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private String cookie;
    private long member;
    private UUID team;
    private HostSessionDTO session;
    private int documents;

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        rows = new TeamProjectRows(jdbc);
        scenario = data.scenario();
        course = scenario.workspace();
        // A review plans only with a model bound to practice reviews; no run calls it.
        AdmittedReviewJobFixtures.snapshot(course, connections, models, bindings, resolver, mapper);
        rows.teamMentoring(workspace(), true);
        cookie = host.signIn("host-reviewer");
        member = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, member, WorkspaceRole.MEMBER);
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                workspace(),
                team,
                member,
                Timestamp.from(JOINED));
        session = host.pair(cookie);
    }

    @Test
    void shouldRequireTheScopeInTheTokenEvenWhenThePluginKindGrantsBoth() {
        offer();
        String submitToken = tokenWith(HostScope.SUBMIT.value());
        String readToken = tokenWith(HostScope.READ_FEEDBACK.value());
        String project = path(team);

        for (String uri : List.of("/host/teams", project)) {
            forbidden(readToken, HttpMethod.GET, uri);
            host.get(submitToken, uri).expectStatus().isOk().expectBody(Void.class);
        }
        for (String operation : List.of("/previews", "/submissions", "/reviews")) {
            forbidden(readToken, HttpMethod.POST, project + operation);
        }

        var draft = draft();
        http.post()
                .uri(project + "/previews")
                .headers(h -> h.setBearerAuth(submitToken))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(draft)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        var version = submit(submitToken, team, null, draft);
        var started = Objects.requireNonNull(request(submitToken, team, version.versionId())
                .expectStatus()
                .isOk()
                .expectBody(HostReviewStartedDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(reviewsOf(version.versionId())).containsExactly(started.reviewId());

        var latest = Objects.requireNonNull(host.get(submitToken, project)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody())
                .at("/items/0/latestReview");
        assertThat(latest).isEqualTo(json(summary(started, version, "Review queued", true)));
        String review = project + "/reviews/" + started.reviewId();
        forbidden(submitToken, HttpMethod.GET, review);
        host.get(readToken, review).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldIgnoreARetiredScopeOnAnExistingToken() {
        String legacy = tokenWith("host:submit host:feedback:read host:mentor:converse");
        host.get(legacy, "/host/teams").expectStatus().isOk().expectBody(Void.class);
        forbidden(tokenWith("host:mentor:converse"), HttpMethod.GET, "/host/teams");
    }

    private String tokenWith(String scopes) {
        var audience = new TokenConstraints.ScopedAudience(auth.audience() + "-host", scopes);
        var constraints =
                TokenConstraints.scopedClientSession(sessionId(), session.sessionExpiresAt(), Instant.now(), audience);
        return issuer.issueForClientSession(member, constraints, null, null).value();
    }

    private void forbidden(String token, HttpMethod method, String uri) {
        var refused = problem(
                http.method(method)
                        .uri(uri)
                        .header(HttpHeaders.ORIGIN, "null")
                        .headers(h -> h.setBearerAuth(token))
                        .exchange()
                        .expectHeader()
                        .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                        .expectHeader()
                        .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)
                        .expectHeader()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON),
                HttpStatus.FORBIDDEN);
        assertThat(refused)
                .as(uri)
                .containsEntry("status", 403)
                .containsEntry("title", "Forbidden")
                .containsEntry("detail", "Your account does not have access to this.");
    }

    @Test
    void shouldStartTheReviewOfTheMembersOwnVersionAndAnswerTheSameReviewAgain() {
        offer();
        var version = submit();

        var started = started(version.versionId());

        assertThat(jdbc.queryForMap(
                        "SELECT kind, version_kind, audience, audience_team_id, item_version, origin, requested_by_id"
                                + " FROM review WHERE id = ?",
                        started.reviewId()))
                .containsEntry("kind", "ITEM")
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("audience", "TEAM")
                .containsEntry("audience_team_id", team)
                .containsEntry("item_version", version.versionId().toString())
                .containsEntry("origin", "REQUEST")
                .containsEntry("requested_by_id", member);
        assertThat(started(version.versionId())).isEqualTo(started);
        assertThat(reviewsOf(version.versionId())).containsExactly(started.reviewId());
    }

    @Test
    void shouldPassTheRefusalOfTheReviewRequestThroughWhenTheTeamHasNoSetup() {
        var version = submit();
        var refusal = catchThrowableOfType(
                ErrorResponseException.class,
                () -> teamReviewRequests.request(workspace(), team, member, version.versionId(), null));

        var answered = problem(
                request(team, version.versionId()),
                HttpStatus.valueOf(refusal.getStatusCode().value()));

        assertThat(stable(answered)).isEqualTo(problemOf(refusal));
        assertThat(reviewsOf(version.versionId())).isEmpty();
    }

    @Test
    void shouldRefuseTheReviewOfATeamProjectThatTheMemberDoesNotBelongToOrThatThePathNamesByTheProvidersId() {
        offer();
        var version = submit();
        UUID notMine = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Not mine', now())",
                notMine,
                workspace());
        var unknown = stable(problem(request(UUID.randomUUID(), version.versionId()), HttpStatus.NOT_FOUND));

        assertThat(unknown)
                .containsEntry("type", ProblemType.UNKNOWN_TEAM.uri().toString())
                .containsEntry("detail", "This team project does not exist.");
        assertThat(stable(problem(request(notMine, version.versionId()), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        assertThat(stable(problem(request("1234567890123456789", version.versionId()), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        assertThat(stable(problem(read("1234567890123456789", UUID.randomUUID()), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        assertThat(reviewsOf(version.versionId())).isEmpty();
    }

    @Test
    void shouldReadTheQueuedReviewOfTheTeamAndSayWhyItHasNoObservationYet() {
        offer();
        var version = submit();
        var started = started(version.versionId());

        var body = Objects.requireNonNull(read(team, started.reviewId())
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());

        assertThat(body.has("evidenceText")).as("absent, not null").isFalse();
        assertThat(mapper.treeToValue(body, HostReviewDTO.class))
                .isEqualTo(new HostReviewDTO(
                        started.reviewId(),
                        version.itemId(),
                        version.versionId(),
                        version.sequence(),
                        "Review queued",
                        false,
                        "Only current members of your team can see this review’s observations.",
                        true,
                        null,
                        "Hephaestus is waiting to review this version."
                                + " Its observations appear here once it records them.",
                        List.of()));
    }

    @Test
    void shouldSayEvidenceNoLongerAvailableOnceTheReviewedVersionHasEnded() {
        offer();
        var version = submit();
        var started = started(version.versionId());
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                workspace(),
                version.versionId());

        assertThat(reviewOf(team, started.reviewId()))
                .isEqualTo(new HostReviewDTO(
                        started.reviewId(),
                        version.itemId(),
                        version.versionId(),
                        version.sequence(),
                        "Review queued",
                        false,
                        "Only current members of your team can see this review’s observations.",
                        false,
                        "Evidence no longer available",
                        null,
                        List.of()));
    }

    @Test
    void shouldReadAReviewOfAnotherTeamOfTheMemberLikeAnUnknownReview() {
        offer();
        UUID second = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Second', now())",
                second,
                workspace());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace(),
                second,
                member);
        var started = started(submit().versionId());

        var unknown = stable(problem(read(second, UUID.randomUUID()), HttpStatus.NOT_FOUND));

        assertThat(stable(problem(read(second, started.reviewId()), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        read(team, started.reviewId()).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldAnswerAWorkspaceAdminOutsideTheTeamLikeAnUnknownTeam() {
        offer();
        var version = submit();
        var started = started(version.versionId());
        String adminCookie = host.signIn("host-admin");
        memberships.createMembership(course, McpAuthorizationFlow.accountId(adminCookie), WorkspaceRole.ADMIN);
        String token = host.pair(adminCookie).accessToken();
        var unknown = stable(problem(
                host.get(token, path(UUID.randomUUID()) + "/reviews/" + started.reviewId()), HttpStatus.NOT_FOUND));

        assertThat(unknown).containsEntry("type", ProblemType.UNKNOWN_TEAM.uri().toString());
        assertThat(stable(
                        problem(host.get(token, path(team) + "/reviews/" + started.reviewId()), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        assertThat(stable(problem(request(token, team, version.versionId()), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        assertThat(stable(problem(host.get(token, path(team)), HttpStatus.NOT_FOUND)))
                .isEqualTo(unknown);
        assertThat(reviewsOf(version.versionId())).containsExactly(started.reviewId());
    }

    @Test
    void shouldSendTheOutcomeAndSeverityNamesBesideTheirDisplayText() {
        var teams = new TeamStorageData(JdbcClient.create(jdbc), data);
        long board = teams.teamItem(course, team, "team.board");
        long item = teams.item(course, "team.board", board);
        var capture = Objects.requireNonNull(
                transactions.execute(status -> teams.capturedBoard(course, board, member, LABEL)));
        UUID version = capture.versionId();
        String citations = "[" + citation(version, "team.work.elements", "board", "sticky") + "]";
        UUID result = Objects.requireNonNull(transactions.execute(
                status -> teams.resultWithProblemCitations(scenario, team, item, version, RECORDED, citations)));

        read(team, sealedReview(result))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.observations[0].outcome")
                .isEqualTo("NOT_MET")
                .jsonPath("$.observations[0].outcomeText")
                .isEqualTo("Not met")
                .jsonPath("$.observations[0].problems[0].severity")
                .isEqualTo("MAJOR")
                .jsonPath("$.observations[0].problems[0].severityText")
                .isEqualTo("Major");
    }

    private UUID sealedReview(UUID result) {
        UUID review = Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id = ?",
                Timestamp.from(RECORDED),
                Timestamp.from(RECORDED),
                review);
        jdbc.update("UPDATE review_item SET result_id = ?, state = 'JUDGED' WHERE review_id = ?", result, review);
        jdbc.update("""
                UPDATE review_item
                SET detail = jsonb_set(detail, '{custody}', jsonb_build_object(
                  'complete', true, 'refused', false, 'repositoryIds', '[]'::jsonb, 'sourceJobIds', '[]'::jsonb))
                WHERE workspace_id = ? AND review_id = ? AND result_id = ?
                """, workspace(), review, result);
        return review;
    }

    @Test
    void shouldNameEachCitedElementOfAnObservationByItsStoredLabel() {
        var teams = new TeamStorageData(JdbcClient.create(jdbc), data);
        long board = teams.teamItem(course, team, "team.board");
        long item = teams.item(course, "team.board", board);
        var capture = Objects.requireNonNull(
                transactions.execute(status -> teams.capturedBoard(course, board, member, LABEL)));
        UUID version = capture.versionId();
        String evidence = """
                {"citations":[%s,%s]}
                """.formatted(
                        citation(version, "team.work.elements", "board", "sticky"),
                        citation(version, "team.work.supporting", "notes", "note"));
        UUID result = Objects.requireNonNull(transactions.execute(
                status -> teams.resultWithEvidence(scenario, team, item, version, RECORDED, evidence)));
        UUID review = sealedReview(result);
        var stored = jdbc.queryForMap(
                "SELECT r.summary, v.name FROM result r LEFT JOIN practice_version v ON v.id = r.practice_version_id"
                        + " WHERE r.id = ?",
                result);

        assertThat(reviewOf(team, review))
                .isEqualTo(new HostReviewDTO(
                        review,
                        board,
                        version,
                        1,
                        "Review complete",
                        true,
                        "Only current members of your team can see this review’s observations.",
                        true,
                        null,
                        null,
                        List.of(new HostReviewObservationDTO(
                                result,
                                String.valueOf(stored.get("name")),
                                HostReviewDTO.Outcome.MET,
                                "Met",
                                (String) stored.get("summary"),
                                RECORDED,
                                List.of(),
                                List.of(
                                        new HostObservationCitationDTO(
                                                version, capture.boardSnapshotId(), "sticky", LABEL),
                                        new HostObservationCitationDTO(
                                                version, capture.notesSnapshotId(), "note", LABEL))))));
    }

    @Test
    void shouldListEachItemOfTheTeamWithItsNewestVersion() {
        var first = submit();
        var newer = submit(team, first.itemId());
        var other = submit();

        assertThat(teamRead(team)).isEqualTo(json(detail(List.of(item(other, null), item(newer, null)))));
    }

    @Test
    void shouldNameTheLatestReviewOfAnItemOnceOneIsAskedFor() {
        offer();
        var first = submit();
        var second = submit();

        assertThat(teamRead(team)).isEqualTo(json(detail(List.of(item(second, null), item(first, null)))));

        var started = started(first.versionId());

        assertThat(teamRead(team))
                .isEqualTo(json(detail(
                        List.of(item(second, null), item(first, summary(started, first, "Review queued", true))))));
    }

    // The latest review belongs to the highest version that has one, so a later review of an older version does not
    // replace it.
    @Test
    void shouldKeepTheReviewOfTheNewerVersionWhenAnOlderVersionIsReviewedLater() {
        offer();
        var first = submit();
        var newer = submit(team, first.itemId());
        var finished = started(newer.versionId());
        end(finished.reviewId(), "COMPLETE");
        var late = started(first.versionId());

        assertThat(late.reviewId()).isNotEqualTo(finished.reviewId());
        assertThat(teamRead(team))
                .isEqualTo(json(detail(List.of(item(newer, summary(finished, newer, "Review complete", true))))));
    }

    @Test
    void shouldNameTheLastRequestedReviewOfAnOlderVersionWhileTheNewestVersionHasNone() {
        offer();
        var first = submit();
        var failed = started(first.versionId());
        end(failed.reviewId(), "FAILED");
        var again = started(first.versionId());
        var newer = submit(team, first.itemId());

        assertThat(again.reviewId()).isNotEqualTo(failed.reviewId());
        assertThat(teamRead(team))
                .isEqualTo(json(detail(List.of(item(newer, summary(again, first, "Review queued", true))))));
    }

    @Test
    void shouldKeepTheTeamsReviewOfAVersionThatStaffTryAPracticeOnLater() {
        offer();
        var version = submit();
        var review = started(version.versionId());
        end(review.reviewId(), "FAILED");
        var trial = started(version.versionId());
        // A trial starts on an admin's route; only this fixture turns the team's second review into one.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET origin = 'TRIAL' WHERE id = ? AND workspace_id = ?",
                    trial.reviewId(),
                    workspace());
        });

        assertThat(trial.reviewId()).isNotEqualTo(review.reviewId());
        assertThat(teamRead(team).at("/items/0/latestReview/reviewId").asString())
                .isEqualTo(review.reviewId().toString());
    }

    @Test
    void shouldAnswerTheTeamReadLikeAnUnknownTeamWithNoItemsWhereTheMemberCannotSubmit() {
        offer();
        started(submit().versionId());
        String outsiderCookie = host.signIn("host-outsider");
        memberships.createMembership(course, McpAuthorizationFlow.accountId(outsiderCookie), WorkspaceRole.MEMBER);
        var outsider = host.pair(outsiderCookie);
        var unknown = stable(problem(host.get(outsider.accessToken(), path(UUID.randomUUID())), HttpStatus.NOT_FOUND));

        var notAMember = problem(host.get(outsider.accessToken(), path(team)), HttpStatus.NOT_FOUND);
        rows.teamMentoring(workspace(), false);
        var mentorOff = problem(host.get(session.accessToken(), path(team)), HttpStatus.NOT_FOUND);

        assertThat(unknown).containsEntry("type", ProblemType.UNKNOWN_TEAM.uri().toString());
        for (var refused : List.of(notAMember, mentorOff)) {
            assertThat(stable(refused)).isEqualTo(unknown);
            assertThat(refused).doesNotContainKeys("items", "teamName");
        }
    }

    @Test
    void shouldAnswerBothReviewRoutesLikeAnUnknownTeamOnceTheTeamMentorIsOff() {
        offer();
        var version = submit();
        var started = started(version.versionId());
        var unknown = stable(problem(read(UUID.randomUUID(), started.reviewId()), HttpStatus.NOT_FOUND));
        rows.teamMentoring(workspace(), false);

        var reading = problem(read(team, started.reviewId()), HttpStatus.NOT_FOUND);
        var asking = problem(request(team, version.versionId()), HttpStatus.NOT_FOUND);

        assertThat(unknown).containsEntry("type", ProblemType.UNKNOWN_TEAM.uri().toString());
        assertThat(stable(reading)).isEqualTo(unknown);
        assertThat(stable(asking)).isEqualTo(unknown);
        assertThat(reading).doesNotContainKeys("observations", "statusText");
        assertThat(reviewsOf(version.versionId())).containsExactly(started.reviewId());
    }

    @Test
    void shouldShowTheReviewOfAnEndedVersionWithoutItsEvidenceAndNoReviewOfAnotherTeam() {
        offer();
        var first = submit();
        var started = started(first.versionId());
        var newer = submit(team, first.itemId());
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                workspace(),
                first.versionId());
        UUID second = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Second', now())",
                second,
                workspace());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace(),
                second,
                member);
        offer(second);
        started(second, submit(second, null).versionId());

        assertThat(teamRead(team))
                .isEqualTo(json(detail(List.of(item(newer, summary(started, first, "Review queued", false))))));
    }

    @Test
    void shouldFindTheLatestReviewOfTheItemThatTheNewestKeyOfANodeWentToForEveryMemberOfTheTeam() {
        offer();
        UUID first = UUID.randomUUID();
        UUID again = UUID.randomUUID();
        var version = submit(session.accessToken(), team, null, draft(first, "7:1"));
        var earlier = started(version.versionId());
        // The node is submitted again: the plugin writes the new key over the old one.
        var next = submit(session.accessToken(), team, version.itemId(), draft(again, "7:1"));
        var latest = started(next.versionId());
        String teammateCookie = host.signIn("host-teammate");
        long teammate = McpAuthorizationFlow.accountId(teammateCookie);
        memberships.createMembership(course, teammate, WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace(),
                team,
                teammate);
        var expected = json(Map.of(
                "latest",
                Map.of(
                        "itemId", version.itemId(),
                        "reviewId", latest.reviewId(),
                        "requestedAt", stored("SELECT created_at FROM review WHERE id = ?", latest.reviewId()))));

        assertThat(next.itemId()).isEqualTo(version.itemId());
        assertThat(latest.reviewId()).isNotEqualTo(earlier.reviewId());
        assertThat(sourceReview(session.accessToken(), team, again)).isEqualTo(expected);
        assertThat(sourceReview(host.pair(teammateCookie).accessToken(), team, again))
                .isEqualTo(expected);
    }

    @Test
    void shouldFindOnlyItsOwnItemForEachKeyOfTwoSubmissionsOfTheSameNodeId() {
        offer();
        UUID one = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var first = submit(session.accessToken(), team, null, draft(one, "7:1"));
        var firstReview = started(first.versionId());
        var second = submit(session.accessToken(), team, null, draft(other, "7:1"));
        var secondReview = started(second.versionId());

        assertThat(first.itemId()).isNotEqualTo(second.itemId());
        assertThat(sourceReview(session.accessToken(), team, one)
                        .at("/latest/itemId")
                        .asLong())
                .isEqualTo(first.itemId());
        assertThat(sourceReview(session.accessToken(), team, one)
                        .at("/latest/reviewId")
                        .asString())
                .isEqualTo(firstReview.reviewId().toString());
        assertThat(sourceReview(session.accessToken(), team, other)
                        .at("/latest/itemId")
                        .asLong())
                .isEqualTo(second.itemId());
        assertThat(sourceReview(session.accessToken(), team, other)
                        .at("/latest/reviewId")
                        .asString())
                .isEqualTo(secondReview.reviewId().toString());
    }

    @Test
    void shouldNeverMatchACaptureThatCarriedNoKey() {
        offer();
        var older = submit(session.accessToken(), team, null, draft(null, "7:1"));
        started(older.versionId());

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_snapshot WHERE workspace_id = ? AND version_id = ?"
                                + " AND source_key IS NULL",
                        Long.class,
                        workspace(),
                        older.versionId()))
                .isEqualTo(1L);
        assertThat(sourceReview(session.accessToken(), team, UUID.randomUUID())).isEqualTo(json(Map.of()));
    }

    @Test
    void shouldAnswerAnUnknownKeyAKeyOfAnotherTeamOrWorkspaceAndAnEndedOneWithTheSameEmptyAnswer() {
        offer();
        UUID key = UUID.randomUUID();
        var version = submit(session.accessToken(), team, null, draft(key, "7:1"));
        started(version.versionId());
        UUID ended = UUID.randomUUID();
        var withdrawn = submit(session.accessToken(), team, null, draft(ended, "8:1"));
        started(withdrawn.versionId());
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE workspace_id = ? AND id = ?",
                workspace(),
                withdrawn.versionId());
        // The member's own second team, in the same workspace.
        UUID second = rows.team(workspace(), "Second", member);
        var elsewhere = data.scenario().workspace();
        long elsewhereId = Objects.requireNonNull(elsewhere.getId());
        rows.teamMentoring(elsewhereId, true);
        String strangerCookie = host.signIn("host-source-stranger");
        long stranger = McpAuthorizationFlow.accountId(strangerCookie);
        memberships.createMembership(elsewhere, stranger, WorkspaceRole.MEMBER);
        UUID strangersTeam = rows.team(elsewhereId, "Elsewhere", stranger);
        var none = sourceReview(session.accessToken(), team, UUID.randomUUID());

        assertThat(none).as("no review, not null").isEqualTo(json(Map.of()));
        assertThat(sourceReview(session.accessToken(), team, key).has("latest")).isTrue();
        assertThat(sourceReview(session.accessToken(), second, key)).isEqualTo(none);
        assertThat(sourceReview(
                        host.pair(strangerCookie).accessToken(),
                        "/workspaces/" + elsewhere.getWorkspaceSlug() + "/host/teams/" + strangersTeam,
                        key))
                .isEqualTo(none);
        assertThat(sourceReview(session.accessToken(), team, ended)).isEqualTo(none);
    }

    @Test
    void shouldRequireTheFeedbackScopeForTheLatestReviewOfASourceKey() {
        String route = path(team) + "/latest-review?source=" + UUID.randomUUID();
        forbidden(tokenWith(HostScope.SUBMIT.value()), HttpMethod.GET, route);
        host.get(tokenWith(HostScope.READ_FEEDBACK.value()), route)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseAReviewRequestThatCarriesTheSessionCookie() {
        offer();
        var version = submit();

        var refused = problem(
                http.post()
                        .uri(path(team) + "/reviews")
                        .cookie(cookieName, cookie)
                        .headers(h -> h.setBearerAuth(session.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of("versionId", version.versionId()))
                        .exchange(),
                HttpStatus.BAD_REQUEST);

        assertThat(refused)
                .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
        assertThat(reviewsOf(version.versionId())).isEmpty();
    }

    @Test
    void shouldAnswerAPreflightFromThePluginsOriginForBothReviewRoutes() {
        for (var route : Map.of("/reviews", "POST", "/reviews/" + UUID.randomUUID(), "GET")
                .entrySet()) {
            http.options()
                    .uri(path(team) + route.getKey())
                    .header(HttpHeaders.ORIGIN, "null")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, route.getValue())
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                    .expectHeader()
                    .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldRefuseBothReviewRoutesOnceTheSessionIsRevoked() {
        offer();
        var version = submit();
        var started = started(version.versionId());
        http.delete()
                .uri("/user/sessions/{id}", sessionId())
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        for (var response : List.of(request(team, version.versionId()), read(team, started.reviewId()))) {
            assertThat(problem(response, HttpStatus.UNAUTHORIZED))
                    .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        }
        assertThat(reviewsOf(version.versionId())).containsExactly(started.reviewId());
    }

    /** Staff offer the team a review setup with one active team board practice. */
    private void offer() {
        offer(team);
    }

    private void offer(UUID teamProjectId) {
        long practice = Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        workspace(),
                        "team-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind("team.board"),
                        DefinitionTestFixtures.teamBoard(),
                        null,
                        0,
                        scenario.account().getId(),
                        PracticeState.ACTIVE,
                        null,
                        null))
                .getId()));
        setups.offer(workspace(), teamProjectId, List.of(practice), UUID.randomUUID());
    }

    /** A new version of new work, submitted through the host route. */
    private HostSubmittedVersionDTO submit() {
        return submit(team, null);
    }

    /** A new version of the team project's item, or of new work, submitted through the host route. */
    private HostSubmittedVersionDTO submit(UUID teamProjectId, @Nullable Long itemId) {
        return submit(session.accessToken(), teamProjectId, itemId, draft());
    }

    private Map<String, Object> draft() {
        // Each version differs, because a submission equal to the head returns the head.
        return body("""
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"1:2","kind":"sticky","parent":null,"text":"Return the cup at counter %d"}],"limitations":[]}\
                """.formatted(documents++));
    }

    /** A draft of one section, as the plugin captures a selected section node, with the key it made for it. */
    private Map<String, Object> draft(@Nullable UUID sourceKey, String section) {
        var body = body("""
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"%s","kind":"section","parent":null,"name":"Cup return"},\
                {"id":"1:2","kind":"sticky","parent":"%s","text":"Return the cup at counter %d"}],"limitations":[]}\
                """.formatted(section, section, documents++));
        if (sourceKey != null) body.put("sourceKey", sourceKey);
        return body;
    }

    private static Map<String, Object> body(String document) {
        var body = new HashMap<String, Object>();
        body.put("kind", "team.board");
        body.put("normalizer", "figma-selection/1");
        body.put("document", Base64.getEncoder().encodeToString(document.getBytes(StandardCharsets.UTF_8)));
        body.put("title", TITLE);
        return body;
    }

    private HostSubmittedVersionDTO submit(
            String token, UUID teamProjectId, @Nullable Long itemId, Map<String, Object> draft) {
        var body = new HashMap<>(draft);
        body.put("requestKey", UUID.randomUUID());
        if (itemId != null) body.put("itemId", itemId);
        return Objects.requireNonNull(http.post()
                .uri(path(teamProjectId) + "/submissions")
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(HostSubmittedVersionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private HostReviewStartedDTO started(UUID versionId) {
        return started(team, versionId);
    }

    private HostReviewStartedDTO started(UUID teamProjectId, UUID versionId) {
        return Objects.requireNonNull(request(teamProjectId, versionId)
                .expectStatus()
                .isOk()
                .expectBody(HostReviewStartedDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec request(Object teamProjectId, UUID versionId) {
        return request(session.accessToken(), teamProjectId, versionId);
    }

    private WebTestClient.ResponseSpec request(String token, Object teamProjectId, UUID versionId) {
        return http.post()
                .uri(path(teamProjectId) + "/reviews")
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("versionId", versionId))
                .exchange();
    }

    private WebTestClient.ResponseSpec read(Object teamProjectId, UUID reviewId) {
        return host.get(session.accessToken(), path(teamProjectId) + "/reviews/" + reviewId);
    }

    private HostReviewDTO reviewOf(UUID teamProjectId, UUID reviewId) {
        return Objects.requireNonNull(read(teamProjectId, reviewId)
                .expectStatus()
                .isOk()
                .expectBody(HostReviewDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private JsonNode sourceReview(String token, UUID teamProjectId, UUID source) {
        return sourceReview(token, path(teamProjectId), source);
    }

    private JsonNode sourceReview(String token, String teamPath, UUID source) {
        return Objects.requireNonNull(host.get(token, teamPath + "/latest-review?source=" + source)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private JsonNode teamRead(UUID teamProjectId) {
        return Objects.requireNonNull(host.get(session.accessToken(), path(teamProjectId))
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    /** The value as the wire carries it, so that numbers and times compare as the body holds them. */
    private JsonNode json(Object value) {
        return mapper.readTree(mapper.writeValueAsString(value));
    }

    private Map<String, Object> detail(List<Map<String, Object>> items) {
        return Map.of(
                "teamId",
                team,
                "teamName",
                "Cups",
                "workspaceSlug",
                course.getWorkspaceSlug(),
                "workspaceName",
                course.getDisplayName(),
                "items",
                items);
    }

    /** The item of the version, with that version as its newest one. */
    private Map<String, Object> item(HostSubmittedVersionDTO newest, @Nullable Map<String, Object> latestReview) {
        var item = new HashMap<String, Object>(Map.of(
                "itemId", newest.itemId(),
                "kind", "team.board",
                "title", TITLE,
                "newestVersionId", newest.versionId(),
                "newestSequence", newest.sequence(),
                "newestSubmittedAt",
                        stored("SELECT submitted_at FROM team_item_version WHERE id = ?", newest.versionId())));
        if (latestReview != null) item.put("latestReview", latestReview);
        return item;
    }

    private Map<String, Object> summary(
            HostReviewStartedDTO review, HostSubmittedVersionDTO version, String statusText, boolean evidence) {
        return Map.of(
                "reviewId", review.reviewId(),
                "versionId", version.versionId(),
                "sequence", version.sequence(),
                "statusText", statusText,
                "evidenceAvailable", evidence,
                "requestedAt", stored("SELECT created_at FROM review WHERE id = ?", review.reviewId()));
    }

    /** Ends the review as a worker would, through the running state. */
    private void end(UUID reviewId, String status) {
        jdbc.update("UPDATE review SET status = 'RUNNING' WHERE id = ?", reviewId);
        jdbc.update(
                "UPDATE review SET status = ?, completed_at = now(), stop_reason = ? WHERE id = ?",
                status,
                "COMPLETE".equals(status) ? null : "EXECUTION_INCOMPLETE",
                reviewId);
    }

    private Instant stored(String sql, UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Timestamp.class, id))
                .toInstant();
    }

    private String path(Object teamProjectId) {
        return "/workspaces/" + course.getWorkspaceSlug() + "/host/teams/" + teamProjectId;
    }

    /** The refusal as the wire carries it: Spring leaves an {@code about:blank} type out. */
    private static Map<String, @Nullable Object> problemOf(ErrorResponseException refusal) {
        var body = refusal.getBody();
        var type = body.getType();
        Map<String, @Nullable Object> problem = new HashMap<>();
        problem.put("status", body.getStatus());
        problem.put("type", type == null || "about:blank".equals(type.toString()) ? null : type.toString());
        problem.put("title", body.getTitle());
        problem.put("detail", body.getDetail());
        return problem;
    }

    private static String citation(UUID version, String sourceKind, String snapshotKey, String elementId) {
        return """
                {"sourceKind":"%s","anchor":{"versionId":"%s","snapshotKey":"%s","elementId":"%s",
                  "kind":"note","labelAtCapture":"Cups"}}
                """.formatted(sourceKind, version, snapshotKey, elementId);
    }

    private List<@Nullable UUID> reviewsOf(UUID versionId) {
        return jdbc.queryForList(
                "SELECT id FROM review WHERE workspace_id = ? AND item_version = ?",
                UUID.class,
                workspace(),
                versionId.toString());
    }

    private UUID sessionId() {
        return UUID.fromString(
                McpAuthorizationFlow.payload(session.accessToken()).path("sid").asString());
    }

    private long workspace() {
        return Objects.requireNonNull(course.getId());
    }
}
