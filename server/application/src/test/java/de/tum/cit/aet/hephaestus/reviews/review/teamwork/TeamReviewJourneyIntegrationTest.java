package de.tum.cit.aet.hephaestus.reviews.review.teamwork;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewTick;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewDTO.HostPrivateCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.AgentRuntimeTestSupport;
import de.tum.cit.aet.hephaestus.reviews.review.FixedGatewayPort;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectRows;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.io.Serial;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The first integrated proof of a team review: submit a pinned synthetic version from an editor, run the practice
 * review, read the same anchored observation in the app and in the editor, submit a second version that leaves the first
 * as it was, deny everyone else, and withdraw the first version. Only the sandbox container and the model's judgement
 * are stubs. It runs once for each capture that #5411 names, FigJam and Apollon.
 *
 * <p>FigJam runs the whole journey. For each other capture, the test holds the step that it stops at and the answer
 * that the product gives there, so the pull request that adds the capability moves that capture forward. The last one
 * removes the expectation and runs the journey as an ordinary test.
 */
@TestPropertySource(properties = {"hephaestus.auth.dev-login-enabled=true", "hephaestus.mentor.review.enabled=true"})
// The agent runtime without a cluster, as ReviewEndToEndIntegrationTest builds it; the sandbox is the runner stub.
@MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
// Its worker claims every queued review job of the shared database, so its context must not outlive the class.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import({AgentRuntimeTestSupport.class, AgentRuntimeTestSupport.Sandbox.class, ReviewTick.class})
class TeamReviewJourneyIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private ReviewTick tick;

    @Autowired
    private ModelAssignmentService assignments;

    private static final int GATEWAY_PORT = FixedGatewayPort.pick();

    @DynamicPropertySource
    static void agentJobs(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.agent.enabled", () -> "true");
        registry.add("hephaestus.sandbox.gateway.port", () -> GATEWAY_PORT);
        registry.add("hephaestus.agent.sandbox.gateway-url", () -> "http://127.0.0.1:" + GATEWAY_PORT);
        registry.add("hephaestus.sandbox.kubernetes.namespace", () -> "team-review-journey");
        // The stub provider listens on this host.
        registry.add("hephaestus.llm.egress.allow-loopback", () -> "true");
    }

    enum Step {
        STAFF_CREATE_A_TEAM_PROJECT,
        TWO_PEOPLE_JOIN_IT,
        STAFF_OFFER_ONE_REVIEW_SETUP,
        A_MEMBER_SUBMITS_VERSION_1_ONCE,
        A_MEMBER_REQUESTS_ITS_REVIEW_ONCE,
        THE_REVIEW_SEALS_AN_OBSERVATION_WITH_TWO_ANCHORS,
        THE_APP_AND_THE_EDITOR_SHOW_THE_SAME_RESULT,
        A_MEMBER_SUBMITS_VERSION_2,
        VERSION_1_STAYS_AS_CAPTURED_WITHOUT_ITS_LIVE_SOURCE,
        VERSION_2_IS_REVIEWED_AGAINST_VERSION_1,
        NOBODY_OUTSIDE_THE_TEAM_SEES_ANY_OF_IT,
        A_WITHDRAWN_VERSION_SERVES_NOTHING
    }

    /** The first step that the product cannot do for each capture, and what its failure says. */
    static Stream<Arguments> firstMissingSteps() {
        return Stream.of(
                // The only editor that submits is the Figma plugin, and it captures no model.
                Arguments.of(
                        Captures.apollon(),
                        Step.A_MEMBER_SUBMITS_VERSION_1_ONCE,
                        String.valueOf(HttpStatus.UNPROCESSABLE_CONTENT.value())));
    }

    private static final class MissingStep extends AssertionError {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Step step;

        private MissingStep(Step step, AssertionError cause) {
            super("The journey stops at " + step, cause);
            this.step = step;
        }
    }

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WebTestClient http;

    @Autowired
    private AgentRuntimeTestSupport runtime;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private ReviewIntegrationData.Scenario course;
    private HostSessionClient host;
    private TeamReviewDriver product;

    @BeforeEach
    void setUp() {
        // Only a practice for team work can be offered to a team.
        course = data.scenario(new ItemKind("team.board"), DefinitionTestFixtures.teamBoard());
        runtime.bindReviewModel(course.workspace());
        host = new HostSessionClient(http, cookieName);
        product = new HttpTeamReviewDriver(
                http,
                host,
                runtime,
                course.workspace().getWorkspaceSlug(),
                person(course.workspace(), "journey-staff", WorkspaceRole.ADMIN),
                List.of(
                        person(course.workspace(), "journey-first", WorkspaceRole.MEMBER),
                        person(course.workspace(), "journey-second", WorkspaceRole.MEMBER)),
                person(data.scenario().workspace(), "journey-outsider", WorkspaceRole.MEMBER));
    }

    /** The app session of a new person of {@code workspace}. */
    private String person(Workspace workspace, String name, WorkspaceRole role) {
        String session = host.signIn(name);
        memberships.createMembership(workspace, McpAuthorizationFlow.accountId(session), role);
        return session;
    }

    @AfterEach
    void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    @Test
    void shouldPostTheReviewInTheTeamDiscussionOnTheNextTick(@Autowired PracticeRepository practices) {
        course.practice().setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(course.practice());
        var workspace = WorkspaceContext.fromWorkspace(course.workspace(), Set.of(WorkspaceRole.ADMIN), null);
        var binding = assignments.getBindings(workspace).stream()
                .filter(row -> row.getPurpose() == ModelPurpose.PRACTICE_REVIEW)
                .findFirst()
                .orElseThrow();
        assignments.upsertBinding(
                workspace,
                ModelPurpose.CONVERSATION,
                binding.getDataHandlingTier(),
                new ModelAssignmentRequestDTO(
                        null,
                        Objects.requireNonNull(binding.getWorkspaceModel()).getId(),
                        null,
                        true));
        var capture = Captures.figma();
        var team = product.createTeamProject("Cup return");
        var members = product.twoMembers(team);
        // Dev sign-in creates no provider identity. The team writer requires one for each member.
        jdbc.update("""
                WITH provider AS (INSERT INTO identity_provider(type, server_url) VALUES ('GITLAB', ?) RETURNING id)
                INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via)
                SELECT a.id, p.id, a.id::text, 'MANUAL' FROM account a CROSS JOIN provider p WHERE a.id IN (?, ?)
                """, "https://" + UUID.randomUUID() + ".example.test", members.getFirst(), members.getLast());
        var member = members.getFirst();
        var _ = product.offer(team, Objects.requireNonNull(course.practice().getId()));
        var version = product.submit(
                member,
                capture,
                capture.version1(),
                URI.create("https://www.figma.com/board/synthetic-cups"),
                UUID.randomUUID());
        var review = product.requestReview(member, version);
        product.runReview(review, capture.cited());
        var observation = product.readInApp(member, review).observation();
        String text = "The board shows where to return the cups.";
        runtime.answerTool("post_team_feedback", """
                {"body":"%s","citations":["%s"],"choice":null,"revisits":[],"guidance":[]}
                """.formatted(text, observation));
        assertThat(statusOf(review)).isEqualTo("COMPLETE");

        tick.run();

        var owner = PostgreSQLTestContainer.ownerJdbc();
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(owner.queryForList("""
                        SELECT m.body FROM team_message m
                        JOIN team_thread t ON t.id = m.thread_id AND t.workspace_id = m.workspace_id
                        JOIN review_feedback f ON f.workspace_id = t.workspace_id AND f.review_id = t.review_id
                        WHERE t.workspace_id = ? AND t.team_id = ? AND t.review_id = ?
                          AND f.audience = 'TEAM' AND f.state = 'FEEDBACK'
                        """, String.class, workspace.id(), team, review))
                        .containsExactly(text));
    }

    @Test
    void shouldRunTheWholeJourneyWhenCapturedInFigma() {
        journey(Captures.figma());
    }

    @ParameterizedTest(name = "{0} stops at {1}")
    @MethodSource("firstMissingSteps")
    void shouldStillStopAtItsFirstMissingStep(Captures.Capture capture, Step missing, String failure) {
        assertThatThrownBy(() -> journey(capture)).isInstanceOfSatisfying(MissingStep.class, stopped -> {
            assertThat(stopped).hasStackTraceContaining(failure);
            assertThat(stopped.step).isEqualTo(missing);
        });
    }

    /** The same board without a team project: one member captures it, asks for its review and alone reads it. */
    @ParameterizedTest
    @EnumSource(CapturedExtent.class)
    void shouldReviewAMembersOwnCaptureAndShowItToNobodyElse(CapturedExtent extent) {
        var board = privateBoard(extent);
        runtime.settleCiting(
                board.review(),
                board.capture().cited().stream().map(Captures.Cited::quote).toList());

        assertThat(runtime.extentOf(board.review())).isEqualTo(extent.name());
        var read = host.get(board.editor(), board.root() + "/host/reviews/" + board.review())
                .expectStatus()
                .isOk()
                .expectBody(HostPrivateReviewDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(read).observations()).singleElement().satisfies(observation -> {
            assertThat(observation.outcome()).isEqualTo(HostReviewDTO.Outcome.MET);
            assertThat(observation.notReadText()).isEqualTo("Hidden layers and some items were not read.");
            assertThat(observation.citations())
                    .containsExactlyElementsOf(board.capture.cited().stream()
                            .map(cited -> new HostPrivateCitationDTO(cited.elementId(), board.capture.label(cited)))
                            .toList());
        });
        assertThat(jdbc.queryForList(
                        "SELECT person_account_id FROM result WHERE review_id = ?", Long.class, board.review()))
                .as("the result names nobody")
                .hasSize(1)
                .containsOnlyNulls();
        // The row policy of the table hides a person's row from the application's role, so the owner reads it.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT concat_ws(':', audience, coalesce(account_id::text, 'nobody'), state, reason)"
                                        + " FROM review_feedback WHERE review_id = ?",
                                String.class,
                                board.review()))
                .as("the one record of the feedback is about the work and names nobody")
                .containsExactly("WORK:nobody:SILENT:OBSERVATIONS_ONLY");
        String staff = person(board.workspace(), "private-staff", WorkspaceRole.ADMIN);
        var trace = host.get(staff, board.root() + "/practices/reviews/" + board.review() + "/trace")
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        var day = Objects.requireNonNull(trace).path("day").asString();
        assertThat(trace)
                .as("staff learn that a review ran, and neither what it found nor who asked")
                .isEqualTo(JsonMapper.shared().readTree("""
                        {"reviewId": "%s", "audience": "PERSONAL", "status": "COMPLETE", "day": "%s",
                         "contentState": "HIDDEN", "content": null}
                        """.formatted(board.review(), day)));
        assertThat(day).as("the day alone, not the time of the request").endsWith("T00:00:00Z");
        for (String path : List.of("/reviews/" + board.review(), "/reviews/" + board.review() + "/results"))
            for (String reader : List.of(staff, board.session()))
                host.get(reader, board.root() + path)
                        .expectStatus()
                        .isNotFound()
                        .expectBody(Void.class);
        host.get(host.pair(staff).accessToken(), board.root() + "/host/reviews/" + board.review())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /** The member deletes the board while the model reads it: the review ends, and what it found is not stored. */
    @Test
    void shouldEndARunningPrivateReviewWithNoResultOnceItsBoardIsDeleted() {
        var board = privateBoard(CapturedExtent.WHOLE_PAGE);

        runtime.settleWith(
                board.review(),
                () -> http.delete()
                        .uri("/host/captures/" + board.source())
                        .headers(headers -> headers.setBearerAuth(board.editor()))
                        .exchange()
                        .expectStatus()
                        .isNoContent()
                        .expectBody(Void.class));

        assertThat(jdbc.queryForList("SELECT id FROM result WHERE review_id = ?", UUID.class, board.review()))
                .isEmpty();
        assertThat(jdbc.queryForList("SELECT state FROM review_item WHERE review_id = ?", String.class, board.review()))
                .containsExactly("WITHHELD");
        var read = host.get(board.editor(), board.root() + "/host/reviews/" + board.review())
                .expectStatus()
                .isOk()
                .expectBody(HostPrivateReviewDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(read).closed()).isTrue();
        assertThat(read.evidenceAvailable()).isFalse();
        assertThat(read.observations()).isEmpty();
    }

    /** The member turns AI off before the review starts, which cancels it, and later allows AI again. */
    @Test
    void shouldGiveTheMemberANewReviewAfterTheirOwnAiChoiceCancelledTheFirst() {
        var board = privateBoard(CapturedExtent.WHOLE_PAGE);
        choose(board.session(), "NO_AI");
        runtime.settle(board.review());
        assertThat(statusOf(board.review())).isEqualTo("CANCELLED");

        choose(board.session(), "CLOUD");
        UUID second = asked(board.editor(), board.root(), board.version(), board.practice());

        assertThat(second).isNotEqualTo(board.review());
        runtime.settleCiting(
                second,
                board.capture().cited().stream().map(Captures.Cited::quote).toList());
        assertThat(statusOf(second)).isEqualTo("COMPLETE");
        assertThat(asked(board.editor(), board.root(), board.version(), board.practice()))
                .as("a repeat")
                .isEqualTo(second);
    }

    /**
     * A board holds notes of other people, and a capture names no author. So the private review treats such a note as
     * the team review of the same board does: the person who wrote it is not in the team either, and their own AI choice
     * stops neither review, because Hephaestus cannot know whose note it is.
     */
    @Test
    void shouldReadANoteOfAPersonWhoRefusesAiAsTheTeamReviewDoesAndNeverNameThem() {
        var board = privateBoard(CapturedExtent.WHOLE_PAGE);
        String writer = refusing(board.workspace());
        long practice = Objects.requireNonNull(course.practice().getId());
        refusing(course.workspace());
        var team = product.createTeamProject("Notes of others");
        long member = product.twoMembers(team).getFirst();
        product.offer(team, practice);
        var capture = board.capture();
        var submitted = product.submit(
                member,
                capture,
                capture.version1(),
                URI.create("https://www.figma.com/board/synthetic-others"),
                UUID.randomUUID());
        var teamReview = product.requestReview(member, submitted);

        product.runReview(teamReview, capture.cited());
        product.runReview(board.review(), capture.cited());

        // The team's submission does not say how much of the page it holds.
        assertThat(runtime.extentOf(teamReview)).isEqualTo("NOT_KNOWN");
        // Each review cites the note, so each read it.
        assertThat(product.readInApp(member, teamReview).anchors()).hasSize(2);
        var read = host.get(board.editor(), board.root() + "/host/reviews/" + board.review())
                .expectStatus()
                .isOk()
                .expectBody(HostPrivateReviewDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(read).observations())
                .singleElement()
                .satisfies(observation -> assertThat(observation.citations()).hasSize(2));
        for (UUID review : List.of(teamReview, board.review()))
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList(
                                    "SELECT person_account_id FROM result WHERE review_id = ? UNION ALL"
                                            + " SELECT account_id FROM review_feedback WHERE review_id = ?",
                                    Long.class,
                                    review,
                                    review))
                    .as("neither a result nor a feedback record names a person")
                    .isNotEmpty()
                    .containsOnlyNulls();
        host.get(host.pair(writer).accessToken(), board.root() + "/host/reviews/" + board.review())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /** The one rule that protects a note of another person: the workspace lets no AI read shared work. */
    @Test
    void shouldSendNoNoteOfAnotherPersonOnceTheWorkspaceLetsNoAiReadSharedWork() {
        var board = privateBoard(CapturedExtent.WHOLE_PAGE);
        new TeamProjectRows(jdbc)
                .teamMentoring(Objects.requireNonNull(board.workspace().getId()), false);

        runtime.settle(board.review());

        assertThat(statusOf(board.review())).isEqualTo("CANCELLED");
        assertThat(runtime.extentOf(board.review()))
                .as("no sandbox got the board")
                .isNull();
        assertThat(jdbc.queryForList("SELECT id FROM result WHERE review_id = ?", UUID.class, board.review()))
                .isEmpty();
    }

    /** The app session of a new member who lets no AI read their work. */
    private String refusing(Workspace workspace) {
        String session = person(workspace, "note-writer", WorkspaceRole.MEMBER);
        choose(session, "NO_AI");
        return session;
    }

    /** The requester's choice decides the model although the results name nobody. */
    @Test
    void shouldUseOnlyTheModelThatTheOrganizationRunsWhenTheRequesterAllowsNoOther() {
        var board = privateBoard(CapturedExtent.WHOLE_PAGE);
        choose(board.session(), "IN_HOUSE_ONLY");
        runtime.settle(board.review());
        assertThat(statusOf(board.review())).as("only a cloud model was ready").isEqualTo("CANCELLED");

        runtime.bindInHouseReviewModel(board.workspace());
        UUID second = asked(board.editor(), board.root(), board.version(), board.practice());

        // The queued job pins the model that its run may use. The cloud model is still ready.
        assertThat(jdbc.queryForList(
                        "SELECT a.data_handling_tier FROM review_job j JOIN workspace_model_assignment a"
                                + " ON a.workspace_model_id = (j.config_snapshot->'model'->>'modelId')::bigint"
                                + " WHERE j.review_id = ?",
                        String.class,
                        second))
                .containsExactly("IN_HOUSE");
    }

    private @Nullable String statusOf(UUID review) {
        return jdbc.queryForObject("SELECT status FROM review WHERE id = ?", String.class, review);
    }

    private void choose(String session, String choice) {
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?",
                choice,
                McpAuthorizationFlow.accountId(session));
    }

    private UUID asked(String editor, String root, String version, long practice) {
        return UUID.fromString(
                posted(editor, root + "/host/reviews", Map.of("versionId", version, "practiceIds", List.of(practice)))
                        .path("reviewId")
                        .asString());
    }

    /**
     * A member's captured board in a workspace without a team project, and the queued private review that they asked
     * for.
     */
    private PrivateBoard privateBoard(CapturedExtent extent) {
        var space = data.scenario(new ItemKind(ItemKind.CAPTURED_BOARD), DefinitionTestFixtures.capturedBoard());
        runtime.bindCloudReviewModel(space.workspace());
        long workspace = Objects.requireNonNull(space.workspace().getId());
        new TeamProjectRows(jdbc).teamMentoring(workspace, true);
        var capture = Captures.figma();
        String session = person(space.workspace(), "private-asker", WorkspaceRole.MEMBER);
        choose(session, "CLOUD");
        String editor = host.pair(session).accessToken();
        String root = "/workspaces/" + space.workspace().getWorkspaceSlug();

        var source = UUID.randomUUID();
        String version = posted(
                        editor,
                        root + "/host/submissions",
                        Map.of(
                                "kind",
                                ItemKind.CAPTURED_BOARD,
                                "normalizer",
                                "figma-selection/1",
                                "document",
                                Base64.getEncoder()
                                        .encodeToString(capture.version1().getBytes(StandardCharsets.UTF_8)),
                                "title",
                                "Cup return",
                                "sourceKey",
                                source,
                                "extent",
                                extent.name(),
                                "requestKey",
                                UUID.randomUUID()))
                .path("versionId")
                .asString();
        long practice = Objects.requireNonNull(space.practice().getId());
        var review = asked(editor, root, version, practice);
        return new PrivateBoard(space.workspace(), capture, session, editor, root, source, version, practice, review);
    }

    private record PrivateBoard(
            Workspace workspace,
            Captures.Capture capture,
            String session,
            String editor,
            String root,
            UUID source,
            String version,
            long practice,
            UUID review) {}

    private JsonNode posted(String token, String uri, Map<String, ?> body) {
        return Objects.requireNonNull(http.post()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private void journey(Captures.Capture capture) {
        long practice = Objects.requireNonNull(course.practice().getId());
        var team =
                step(Step.STAFF_CREATE_A_TEAM_PROJECT, () -> product.createTeamProject("Cup return " + capture.name()));
        var members = step(Step.TWO_PEOPLE_JOIN_IT, () -> product.twoMembers(team));
        var first = members.getFirst();
        var second = members.getLast();
        step(Step.STAFF_OFFER_ONE_REVIEW_SETUP, () -> product.offer(team, practice));

        // For navigation only: it names no file, so nothing could read the work there.
        var liveLink = URI.create("https://www.figma.com/board/synthetic-" + capture.name());
        var version1 = step(Step.A_MEMBER_SUBMITS_VERSION_1_ONCE, () -> {
            var key = UUID.randomUUID();
            var submitted = product.submit(first, capture, capture.version1(), liveLink, key);
            assertThat(product.submit(first, capture, capture.version1(), liveLink, key))
                    .isEqualTo(submitted);
            return submitted;
        });
        var review = step(Step.A_MEMBER_REQUESTS_ITS_REVIEW_ONCE, () -> {
            var requested = product.requestReview(first, version1);
            assertThat(product.requestReview(second, version1)).isEqualTo(requested);
            return requested;
        });
        var sealed = step(Step.THE_REVIEW_SEALS_AN_OBSERVATION_WITH_TWO_ANCHORS, () -> {
            product.runReview(review, capture.cited());
            var read = product.readInApp(first, review);
            assertThat(read.outcome()).isEqualTo("MET");
            assertThat(read.anchors())
                    .containsExactlyElementsOf(capture.cited().stream()
                            .map(c -> new TeamReviewDriver.Anchor(version1, c.elementId(), capture.label(c)))
                            .toList());
            return read;
        });
        step(Step.THE_APP_AND_THE_EDITOR_SHOW_THE_SAME_RESULT, () -> {
            assertThat(product.readInEditor(second, review)).isEqualTo(sealed);
            return sealed;
        });
        var version2 = step(
                Step.A_MEMBER_SUBMITS_VERSION_2,
                () -> product.submit(second, capture, capture.version2(), liveLink, UUID.randomUUID()));
        // The live work changed: version 2 changes an element that the observation on version 1 cites.
        step(Step.VERSION_1_STAYS_AS_CAPTURED_WITHOUT_ITS_LIVE_SOURCE, () -> {
            assertThat(version2).isNotEqualTo(version1);
            assertThat(product.readInApp(first, review)).isEqualTo(sealed);
            assertThat(product.capturedSnapshot(first, version1)).isEqualTo(capture.version1());
            return sealed;
        });
        var review2 = step(Step.VERSION_2_IS_REVIEWED_AGAINST_VERSION_1, () -> {
            var requested = product.requestReview(second, version2);
            product.runReview(requested, capture.citedInBoth());
            assertThat(product.comparison(first, requested)).isEqualTo("COMPARABLE");
            return requested;
        });
        var outsider = step(Step.NOBODY_OUTSIDE_THE_TEAM_SEES_ANY_OF_IT, () -> {
            var other = product.outsider();
            assertThat(product.statusFor(other, review)).isEqualTo(404);
            // Staff outside the team see a review's operational status only, never its content.
            assertThat(product.statusFor(product.staff(), review)).isEqualTo(404);
            product.leave(team, second);
            assertThat(product.statusFor(second, review)).isEqualTo(404);
            return other;
        });
        step(Step.A_WITHDRAWN_VERSION_SERVES_NOTHING, () -> {
            var removed = capture.removedByVersion2();
            // The reads serve version 1's text while it exists, so their silence after the withdrawal means something.
            var before = product.reads(first);
            assertThat(served(before, removed)).anyMatch(read -> read.startsWith("version 1 serves"));
            // Version 1's source key finds the item, and with it the newest review.
            assertThat(before)
                    .hasEntrySatisfying(
                            "editor latest review",
                            latest -> assertThat(latest.texts()).contains(review2.toString()));
            product.withdraw(first, version1);
            var member = product.reads(first);
            assertThat(served(member, removed)).isEmpty();
            assertStatus(member, "versions", 200);
            assertStatus(member, "reviews", 200);
            assertStatus(member, "decisions", 200);
            assertStatus(member, TeamReviewDriver.EDITOR_TEAMS, 200);
            assertStatus(member, "editor team", 200);
            // Only version 1 carried that key, so after the withdrawal the key finds no item.
            assertThat(member).hasEntrySatisfying("editor latest review", latest -> {
                assertThat(latest.status()).isEqualTo(200);
                assertThat(latest.texts()).isEmpty();
            });
            // A member still finds the withdrawn version and its review, without the evidence.
            for (var version : List.of("version 1", "version 2")) {
                assertStatus(member, version, 200);
                assertStatus(member, "detail of review of " + version, 200);
                assertStatus(member, "coverage of review of " + version, 200);
                assertStatus(member, "comparison of " + version, 200);
                assertStatus(member, "editor review of " + version, 200);
            }
            assertStatus(member, "review of version 1", HttpStatus.GONE.value());
            assertStatus(member, "review of version 2", 200);
            // The discussion of the review ends with the version, and a comparison with it has no baseline.
            assertStatus(member, "discussion of version 1", 404);
            assertStatus(member, "discussion of version 2", 200);
            assertThat(product.comparison(first, review2)).isEqualTo("NOT_COMPARABLE");
            for (var person : List.of(outsider, second)) {
                var reads = new HashMap<>(product.reads(person));
                assertThat(served(reads, removed)).isEmpty();
                // The editor's list of teams answers everyone, without this team.
                var teams = reads.remove(TeamReviewDriver.EDITOR_TEAMS);
                if (teams != null) assertThat(teams.texts()).doesNotContain(team.toString());
                assertThat(reads.values())
                        .extracting(TeamReviewDriver.Answer::status)
                        .containsOnly(404);
            }
            return sealed;
        });
    }

    private static void assertStatus(Map<String, TeamReviewDriver.Answer> reads, String read, int expected) {
        assertThat(Objects.requireNonNull(reads.get(read), read).status())
                .as(read)
                .isEqualTo(expected);
    }

    /** Each read that serves a line of {@code removed}, with the line. */
    private static List<String> served(Map<String, TeamReviewDriver.Answer> reads, List<String> removed) {
        return reads.entrySet().stream()
                .flatMap(read -> removed.stream()
                        .filter(line -> read.getValue().texts().stream().anyMatch(text -> text.contains(line)))
                        .map(line -> read.getKey() + " serves \"" + line + "\""))
                .toList();
    }

    private static <T> T step(Step step, Supplier<T> action) {
        try {
            return action.get();
        } catch (AssertionError failure) {
            throw new MissingStep(step, failure);
        }
    }
}
