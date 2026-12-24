package de.tum.cit.aet.hephaestus.reviews.project;

import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.problem;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.stable;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostLatestPrivateReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewDTO.HostPrivateCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostPrivateReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.project.dto.HostCapturedVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectRows;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * A member previews and submits a board, asks for its private review and reads it, through the host routes that name a
 * workspace and no team (ADR 0165, ADR 0175). Only that member reads it, while they are a member of the workspace.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostPrivateReviewControllerIntegrationTest extends RealAuthIntegrationTest {
    private static final String REVIEWS = "/reviews";
    private static final String SUBMISSIONS = "/submissions";
    private static final String PREVIEWS = "/previews";

    @Autowired
    private WebTestClient http;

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
    private PracticeVersionService practiceVersions;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    private PrivateReviewRows rows;
    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private Person asker;
    private long practice;

    private record Person(long account, String token) {}

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        rows = new PrivateReviewRows(jdbc, transactions, new TeamStorageData(JdbcClient.create(jdbc), data));
        scenario = data.scenario();
        course = scenario.workspace();
        new TeamProjectRows(jdbc).teamMentoring(workspace(), true);
        model(LlmDataOperator.PROVIDER);
        practice = practice(PracticeState.ACTIVE);
        asker = person("board-asker", WorkspaceRole.MEMBER);
        choose(asker, "CLOUD");
    }

    // --- The lists
    // ----------------------------------------------------------------------------------------------------

    @Test
    void shouldListTheMembersWorkspacesAndSayWhichTakesAPrivateReview() {
        var elsewhere = data.scenario().workspace();
        memberships.createMembership(elsewhere, asker.account(), WorkspaceRole.MEMBER);
        data.scenario();

        var listed = read(asker, "/host/workspaces", JsonNode.class);

        assertThat(listed.valueStream()
                        .map(one -> one.path("slug").asString() + " "
                                + one.path("privateReviews").asBoolean()))
                .containsExactlyInAnyOrder(
                        course.getWorkspaceSlug() + " true", elsewhere.getWorkspaceSlug() + " false");

        memberships.leave(elsewhere.getId(), asker.account());
        assertThat(read(asker, "/host/workspaces", JsonNode.class)).hasSize(1);
    }

    @Test
    void shouldListOnlyThePracticesThatCanReviewABoardNow() {
        practice(PracticeState.DRAFT);

        assertThat(read(asker, path("/practices"), JsonNode.class)
                        .valueStream()
                        .map(one -> one.path("practiceId").asLong()))
                .containsExactly(practice);
    }

    // --- The capture
    // --------------------------------------------------------------------------------------------------

    @Test
    void shouldPreviewWhatASubmissionWouldStoreAndWarnOfOtherPeoplesNotesAndStoreNothing() {
        var draft = draft(UUID.randomUUID(), "Return the cup");

        var preview = Objects.requireNonNull(post(asker, PREVIEWS, draft)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());

        assertThat(preview.path("elements")).hasSize(1);
        assertThat(preview.toString()).contains("Return the cup");
        assertThat(preview.path("otherPeopleText").asString())
                .isEqualTo("This can contain other people’s notes. They also go to the AI model of this workspace.");
        assertThat(rows.works(workspace())).isZero();
        assertThat(rows.versions(workspace())).isZero();
    }

    @Test
    void shouldAnswerTheStoredVersionForTheSameKeyAndForTheSameBytes() {
        UUID source = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        var stored = submitted(asker, draft(source, "Return the cup"), key, HttpStatus.CREATED);

        assertThat(stored.created()).isTrue();
        assertThat(stored.expiresAt()).isAfter(stored.capturedAt().plusSeconds(364L * 86_400));
        var repeated = submitted(asker, draft(source, "Return the cup"), key, HttpStatus.OK);
        var sameBytes = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.OK);
        for (var again : List.of(repeated, sameBytes)) {
            assertThat(again.created()).isFalse();
            assertThat(again.versionId()).isEqualTo(stored.versionId());
        }
        assertThat(problem(submit(asker, draft(source, "Another text"), key), HttpStatus.CONFLICT))
                .containsEntry("type", ProblemType.REQUEST_KEY_REUSED.uri().toString());
        assertThat(rows.versions(workspace())).isEqualTo(1);

        submitted(asker, draft(source, "Another text"), UUID.randomUUID(), HttpStatus.CREATED);
        assertThat(rows.versions(workspace())).isEqualTo(2);
        assertThat(rows.works(workspace()))
                .as("the same node is one piece of work")
                .isEqualTo(1);
    }

    @Test
    void shouldKeepAPartAndTheWholePageOfOneDocumentApart() {
        UUID source = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        var part = draft(source, "Return the cup", CapturedExtent.PART_OF_PAGE.name());
        var whole = draft(source, "Return the cup", CapturedExtent.WHOLE_PAGE.name());
        var first = submitted(asker, part, key, HttpStatus.CREATED);

        assertThat(problem(submit(asker, whole, key), HttpStatus.CONFLICT))
                .containsEntry("type", ProblemType.REQUEST_KEY_REUSED.uri().toString());
        var second = submitted(asker, whole, UUID.randomUUID(), HttpStatus.CREATED);
        assertThat(submitted(asker, whole, UUID.randomUUID(), HttpStatus.OK).versionId())
                .isEqualTo(second.versionId());

        assertThat(rows.extent(first.versionId())).isEqualTo("PART_OF_PAGE");
        assertThat(rows.extent(second.versionId())).isEqualTo("WHOLE_PAGE");
        assertThat(rows.versions(workspace())).isEqualTo(2);
    }

    @Test
    void shouldRefuseACaptureThatDoesNotSayHowMuchItHolds() {
        var missing = new HashMap<>(draft(UUID.randomUUID(), "Return the cup"));
        missing.remove("extent");
        // A number is no value: 0 would otherwise read as the first one.
        for (var body : List.of(
                missing,
                draft(UUID.randomUUID(), "Return the cup", "SOME"),
                draft(UUID.randomUUID(), "Return the cup", ""),
                draft(UUID.randomUUID(), "Return the cup", 0))) {
            var refused = problem(post(asker, PREVIEWS, body), HttpStatus.BAD_REQUEST);
            assertThat(problem(submit(asker, body, UUID.randomUUID()), HttpStatus.BAD_REQUEST))
                    .containsEntry("type", refused.get("type"));
        }
        assertThat(rows.versions(workspace())).isZero();
    }

    @Test
    void shouldStoreOneVersionForTwoSubmissionsWithOneKeyAtOnce() throws Exception {
        UUID key = UUID.randomUUID();
        var draft = draft(UUID.randomUUID(), "Return the cup");

        var answers = together(() -> submit(asker, draft, key)
                .expectBody(HostCapturedVersionDTO.class)
                .returnResult());

        assertThat(answers).extracting(answer -> answer.getStatus().value()).containsExactlyInAnyOrder(201, 200);
        assertThat(answers)
                .extracting(answer ->
                        Objects.requireNonNull(answer.getResponseBody()).versionId())
                .containsOnly(Objects.requireNonNull(answers.getFirst().getResponseBody())
                        .versionId());
        assertThat(rows.versions(workspace())).isEqualTo(1);
    }

    @Test
    void shouldKeepTheWorkOfTwoMembersWithTheSameSourceKeyApart() {
        UUID source = UUID.randomUUID();
        var other = person("board-other", WorkspaceRole.MEMBER);
        var mine = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        var theirs = submitted(other, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        assertThat(theirs.versionId()).isNotEqualTo(mine.versionId());
        assertThat(rows.works(workspace())).isEqualTo(2);
    }

    // --- The review
    // ---------------------------------------------------------------------------------------------------

    @Test
    void shouldStartThePrivateReviewLaterWhenTheHostStoppedAfterStoring() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        assertThat(reviews()).as("a submission asks for no review").isEmpty();

        var started = started(asker, stored.versionId());

        assertThat(jdbc.queryForMap(
                        "SELECT kind, version_kind, audience, audience_team_id, item_version, origin, requested_by_id"
                                + " FROM review WHERE id = ?",
                        started))
                .containsEntry("kind", "ITEM")
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("audience", "PERSONAL")
                .containsEntry("audience_team_id", null)
                .containsEntry("item_version", stored.versionId().toString())
                .containsEntry("origin", "REQUEST")
                .containsEntry("requested_by_id", asker.account());
        assertThat(started(asker, stored.versionId())).as("a repeat").isEqualTo(started);
        assertThat(reviews()).containsExactly(started);
        assertThat(rows.versions(workspace())).isEqualTo(1);
    }

    @Test
    void shouldStartOneReviewForTwoRequestsAtOnce() throws Exception {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        var answers = together(() -> ask(asker, stored.versionId(), practice)
                .expectBody(JsonNode.class)
                .returnResult()
                .getStatus()
                .value());

        assertThat(answers).contains(200);
        assertThat(reviews()).hasSize(1);
        assertThat(reviews()).containsExactly(started(asker, stored.versionId()));
    }

    @Test
    void shouldRefuseAPracticeThatCannotReviewABoardAndStartNothing() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        long ofPullRequests = Objects.requireNonNull(scenario.practice().getId());

        assertThat(refusal(ask(asker, stored.versionId(), practice, ofPullRequests)))
                .isEqualTo("review.refused.practices-not-eligible");
        problem(ask(asker, stored.versionId()), HttpStatus.BAD_REQUEST);
        assertThat(reviews()).isEmpty();
    }

    @Test
    void shouldShowTheMemberTheObservationsAndNameEachCitedElement() {
        var draft = draft(UUID.randomUUID(), "Return the cup");
        var stored = submitted(asker, draft, UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);

        var shown = read(asker, path(REVIEWS + "/" + review), HostPrivateReviewDTO.class);

        assertThat(shown.closed()).isTrue();
        assertThat(shown.capturedAt()).isEqualTo(stored.capturedAt());
        assertThat(shown.evidenceAvailable()).isTrue();
        assertThat(shown.audienceText()).isEqualTo("Only you can read what this review says.");
        assertThat(shown.observations())
                .singleElement()
                .satisfies(observation -> assertThat(observation.citations())
                        .containsExactly(new HostPrivateCitationDTO(PrivateReviewRows.ELEMENT, "Sticky note")));

        rows.expire(stored.versionId());

        var ended = read(asker, path(REVIEWS + "/" + review), HostPrivateReviewDTO.class);
        assertThat(ended.evidenceAvailable()).isFalse();
        assertThat(ended.capturedAt()).isNull();
        assertThat(ended.observations()).isEmpty();
        assertThat(ended.observationsText())
                .isEqualTo("The board you captured is no longer stored, so this review has no observations to show.");
    }

    // --- Who reads
    // ----------------------------------------------------------------------------------------------------

    @Test
    void shouldAnswerAnotherMemberAndAnAdminLikeForAReviewAndAVersionThatDoNotExist() {
        UUID source = UUID.randomUUID();
        var stored = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);
        var unknownReview = stable(problem(get(asker, path(REVIEWS + "/" + UUID.randomUUID())), HttpStatus.NOT_FOUND));
        var unknownKey = read(asker, latest(UUID.randomUUID()), JsonNode.class);
        var unknownVersion = refusal(ask(asker, UUID.randomUUID(), practice));

        assertThat(unknownKey).as("no review, not null").isEmpty();
        assertThat(Objects.requireNonNull(read(asker, latest(source), HostLatestPrivateReviewDTO.class)
                                .latest())
                        .reviewId())
                .isEqualTo(review);
        for (var role : List.of(WorkspaceRole.MEMBER, WorkspaceRole.ADMIN)) {
            var other = person("board-reader", role);
            choose(other, "CLOUD");
            assertThat(stable(problem(get(other, path(REVIEWS + "/" + review)), HttpStatus.NOT_FOUND)))
                    .as("the review for %s", role)
                    .isEqualTo(unknownReview);
            assertThat(read(other, latest(source), JsonNode.class))
                    .as("the source key for %s", role)
                    .isEqualTo(unknownKey);
            assertThat(refusal(ask(other, stored.versionId(), practice)))
                    .as("a review of the version for %s", role)
                    .isEqualTo(unknownVersion);
        }
        assertThat(reviews()).containsExactly(review);
    }

    @Test
    void shouldCloseEveryRouteToAPersonWhoLeftAndToOneWhoNeverWasAMember() {
        UUID source = UUID.randomUUID();
        var stored = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);
        String cookie = host.signIn("board-stranger");
        var stranger = new Person(
                McpAuthorizationFlow.accountId(cookie), host.pair(cookie).accessToken());
        memberships.leave(workspace(), asker.account());
        var unknown =
                stable(problem(get(stranger, "/workspaces/no-such-workspace/host/practices"), HttpStatus.NOT_FOUND));

        assertThat(unknown)
                .containsEntry("type", ProblemType.UNKNOWN_WORKSPACE.uri().toString());
        for (var reader : List.of(asker, stranger)) {
            var draft = draft(source, "Return the cup");
            for (var refused : Map.of(
                            "practices", get(reader, path("/practices")),
                            "review", get(reader, path(REVIEWS + "/" + review)),
                            "latest review", get(reader, latest(source)),
                            "preview", post(reader, PREVIEWS, draft),
                            "submission", submit(reader, draft, UUID.randomUUID()),
                            "request", ask(reader, stored.versionId(), practice))
                    .entrySet()) {
                assertThat(stable(problem(refused.getValue(), HttpStatus.NOT_FOUND)))
                        .as(refused.getKey())
                        .isEqualTo(unknown);
            }
            assertThat(read(reader, "/host/workspaces", JsonNode.class)).isEmpty();
        }
        assertThat(reviews()).containsExactly(review);
        assertThat(rows.versions(workspace())).isEqualTo(1);
    }

    // --- Which AI may work
    // --------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(
            nullValues = "none",
            value = {
                "none, review.refused.no-ai-choice",
                "NO_AI, review.refused.own-ai-choice",
                "IN_HOUSE_ONLY, review.refused.no-in-house-ai"
            })
    void shouldStartNothingWhenTheRequestersChoiceAllowsNoModelOfTheWorkspace(@Nullable String choice, String reason) {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        choose(asker, choice);

        assertThat(refusal(ask(asker, stored.versionId(), practice))).isEqualTo(reason);
        assertThat(reviews()).isEmpty();

        choose(asker, "CLOUD");
        assertThat(started(asker, stored.versionId())).isNotNull();
    }

    @Test
    void shouldUseOnlyTheModelThatTheOrganizationRunsWhenTheRequesterAllowsNoOther() {
        model(LlmDataOperator.OWN_ORGANISATION);
        choose(asker, "IN_HOUSE_ONLY");
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        UUID review = started(asker, stored.versionId());

        // The job pins the model that its run may use.
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT c.slug FROM review_job j JOIN llm_connection c"
                                + " ON c.id = (j.config_snapshot->'model'->>'connectionId')::bigint WHERE j.review_id = ?",
                        String.class,
                        review))
                .containsExactly("review-own-organisation-" + workspace());
    }

    @Test
    void shouldTakeNoBoardAndStartNoReviewWhileTheWorkspaceLetsNoAiReadSharedWork() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        new TeamProjectRows(jdbc).teamMentoring(workspace(), false);
        var next = draft(UUID.randomUUID(), "Another board");

        for (var refused : List.of(post(asker, PREVIEWS, next), submit(asker, next, UUID.randomUUID())))
            assertThat(problem(refused, HttpStatus.CONFLICT))
                    .containsEntry("type", ProblemType.SHARED_WORK_AI_OFF.uri().toString());
        assertThat(refusal(ask(asker, stored.versionId(), practice))).isEqualTo("review.refused.team-ai-not-permitted");
        assertThat(reviews()).isEmpty();
        assertThat(rows.versions(workspace())).isEqualTo(1);
    }

    // --- The end
    // ------------------------------------------------------------------------------------------------------

    @Test
    void shouldLeaveNoCaptureAndNoObservationOnceTheWorkspaceIsPurged() {
        observed(submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED));
        assertThat(rows.versions(workspace())).isEqualTo(1);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(rows.versions(workspace())).isZero();
        assertThat(rows.works(workspace())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE workspace_id = ?", Long.class, workspace()))
                .isZero();
    }

    @Test
    void shouldAnswerAPreflightFromThePluginsOriginForEachRoute() {
        for (var route : Map.of(
                        "/host/workspaces",
                        "GET",
                        path("/practices"),
                        "GET",
                        path(PREVIEWS),
                        "POST",
                        path(SUBMISSIONS),
                        "POST",
                        path(REVIEWS),
                        "POST",
                        path(REVIEWS + "/" + UUID.randomUUID()),
                        "GET",
                        latest(UUID.randomUUID()),
                        "GET")
                .entrySet()) {
            http.options()
                    .uri(route.getKey())
                    .header(HttpHeaders.ORIGIN, "null")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, route.getValue())
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                    .expectBody(Void.class);
        }
    }

    // --- Helpers
    // ------------------------------------------------------------------------------------------------------

    private Person person(String name, WorkspaceRole role) {
        String cookie = host.signIn(name);
        long account = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, account, role);
        return new Person(account, host.pair(cookie).accessToken());
    }

    private void choose(Person person, @Nullable String choice) {
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = CASE WHEN ? THEN now() END WHERE id = ?",
                choice,
                choice != null,
                person.account());
    }

    private void model(LlmDataOperator operator) {
        AdmittedReviewJobFixtures.declaredReviewBinding(course, operator, connections, models, bindings);
    }

    private long practice(PracticeState state) {
        return Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        workspace(),
                        "board-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind(ItemKind.CAPTURED_BOARD),
                        DefinitionTestFixtures.capturedBoard(),
                        null,
                        0,
                        scenario.account().getId(),
                        state,
                        null,
                        null))
                .getId()));
    }

    private static Map<String, Object> draft(UUID source, String text) {
        return draft(source, text, CapturedExtent.WHOLE_PAGE.name());
    }

    private static Map<String, Object> draft(UUID source, String text, Object extent) {
        return Map.of(
                "extent",
                extent,
                "kind",
                "design.board",
                "normalizer",
                "figma-selection/1",
                "document",
                Base64.getEncoder()
                        .encodeToString(PrivateReviewRows.document(text).getBytes(StandardCharsets.UTF_8)),
                "title",
                "Cups",
                "sourceKey",
                source);
    }

    private WebTestClient.ResponseSpec submit(Person person, Map<String, Object> draft, UUID requestKey) {
        var body = new HashMap<>(draft);
        body.put("requestKey", requestKey);
        return post(person, SUBMISSIONS, body);
    }

    private HostCapturedVersionDTO submitted(
            Person person, Map<String, Object> draft, UUID requestKey, HttpStatus status) {
        return Objects.requireNonNull(submit(person, draft, requestKey)
                .expectStatus()
                .isEqualTo(status)
                .expectBody(HostCapturedVersionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec ask(Person person, UUID version, Long... practices) {
        return post(person, REVIEWS, Map.of("versionId", version, "practiceIds", List.of(practices)));
    }

    private UUID started(Person person, UUID version) {
        return Objects.requireNonNull(ask(person, version, practice)
                        .expectStatus()
                        .isOk()
                        .expectBody(HostPrivateReviewStartedDTO.class)
                        .returnResult()
                        .getResponseBody())
                .reviewId();
    }

    /** The asker's closed review of the version, with one observation. */
    private UUID observed(HostCapturedVersionDTO version) {
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = 'design.board'", Long.class, workspace()));
        UUID result = rows.observation(
                scenario, asker.account(), item, version.versionId(), "Name who returns the cups", Instant.now());
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    /** The label code of a refused review request. */
    private static String refusal(WebTestClient.ResponseSpec response) {
        var refused = problem(response, HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused)
                .containsEntry("type", ProblemType.REVIEW_REFUSED.uri().toString());
        return String.valueOf(((Map<?, ?>) Objects.requireNonNull(refused.get("label"))).get("code"));
    }

    /** The private reviews of the workspace's boards. */
    private List<@Nullable UUID> reviews() {
        return jdbc.queryForList(
                "SELECT v.id FROM review v JOIN item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                        + " WHERE v.workspace_id = ? AND i.kind = 'design.board'",
                UUID.class,
                workspace());
    }

    private static <T> List<T> together(Callable<T> call) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var calls = new ArrayList<Callable<T>>();
            for (int i = 0; i < 2; i++)
                calls.add(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    return call.call();
                });
            var answers = new ArrayList<T>();
            for (var answer : pool.invokeAll(calls)) answers.add(answer.get());
            return answers;
        }
    }

    private WebTestClient.ResponseSpec post(Person person, String operation, Map<String, Object> body) {
        return http.post()
                .uri(path(operation))
                .headers(headers -> headers.setBearerAuth(person.token()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec get(Person person, String uri) {
        return host.get(person.token(), uri);
    }

    private <T> T read(Person person, String uri, Class<T> type) {
        return Objects.requireNonNull(get(person, uri)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private String latest(UUID source) {
        return path("/latest-review?source=" + source);
    }

    private String path(String operation) {
        return "/workspaces/" + course.getWorkspaceSlug() + "/host" + operation;
    }

    private long workspace() {
        return Objects.requireNonNull(course.getId());
    }
}
