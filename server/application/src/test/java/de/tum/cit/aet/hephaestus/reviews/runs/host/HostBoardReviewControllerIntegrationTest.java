package de.tum.cit.aet.hephaestus.reviews.runs.host;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient.problem;
import static de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient.stable;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmDataOperator;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.context.evidence.host.dto.HostCapturedVersionDTO;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.requests.host.dto.HostBoardReviewStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.host.dto.HostBoardReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.host.dto.HostBoardReviewDTO.HostBoardCitationDTO;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.DatabaseTestUtils;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * A member previews and submits a board, asks for its review and reads it, through the host routes of a workspace
 * (ADR 0165, ADR 0175). Every current member who has the board's key reads the board's reviews.
 */
class HostBoardReviewControllerIntegrationTest extends AbstractHostSessionIntegrationTest {
    private static final String WORKFLOW = "board-clarity";
    private static final String REVIEWS = "/reviews";
    private static final String SUBMISSIONS = "/submissions";
    private static final String PREVIEWS = "/previews";

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseTestUtils restrictions;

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
    private PublishedCriteria published;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private BoardCaptures captures;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private CapturedVersionRepository versions;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;

    @Autowired
    private BoardStorageData rows;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private Person asker;

    private record Person(long account, String token) {}

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        scenario = data.scenario();
        course = scenario.workspace();
        rows.takesBoardReviews(course, true);
        model(LlmDataOperator.PROVIDER);
        workflow(WORKFLOW, "design", null);
        asker = person("board-asker", WorkspaceRole.MEMBER);
        choose(asker, "CLOUD");
    }

    // --- The lists
    // ----------------------------------------------------------------------------------------------------

    @Test
    void shouldListTheMembersWorkspacesAndSayWhichTakeBoardReviews() {
        var elsewhere = data.scenario().workspace();
        memberships.createMembership(elsewhere, asker.account(), WorkspaceRole.ADMIN);
        data.scenario();

        var listed = read(asker, "/host/workspaces", JsonNode.class);

        assertThat(listed.valueStream()
                        .map(one -> String.join(
                                " ",
                                one.path("slug").asString(),
                                one.path("boardReviews").toString(),
                                one.path("managesPractices").toString())))
                .containsExactlyInAnyOrder(
                        course.getWorkspaceSlug() + " true false", elsewhere.getWorkspaceSlug() + " false true");

        memberships.leave(elsewhere.getId(), asker.account());
        assertThat(read(asker, "/host/workspaces", JsonNode.class)).hasSize(1);
    }

    @Test
    void shouldListOnlyTheWorkflowsThatCanReviewABoardNow() {
        var off = workflow("board-off", "design", null);
        published.turnOff(workspace(), off);
        // Nobody has a role on a captured board, so nobody could be asked about.
        workflow("board-author", "design", "author");
        workflow("pull-request", "pull_request", "author");
        workflow("file-node", "design", null, "design.file.node");

        assertThat(read(asker, path("/workflows"), JsonNode.class)
                        .valueStream()
                        .map(one -> one.path("key").asString()))
                .containsExactly(WORKFLOW);
    }

    @Test
    void shouldReviewABoardAgainstAPracticeThatAnAdminWrote() {
        long version = published.followPractice(
                workspace(), "starts-with-the-goal", "The board starts with the goal.", "design");
        assertThat(read(asker, path("/workflows"), JsonNode.class)
                        .valueStream()
                        .map(one -> one.path("name").asString()))
                .contains("Clear words");
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        var review = ask(asker, stored.versionId(), "starts-with-the-goal")
                .expectStatus()
                .isOk()
                .expectBody(HostBoardReviewStartedDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(jdbc.queryForList(
                        "SELECT workflow_version_id FROM reviews.review_workflow WHERE review_id = ?",
                        Long.class,
                        Objects.requireNonNull(review).reviewId()))
                .containsExactly(version);
    }

    // --- The capture
    // --------------------------------------------------------------------------------------------------

    @Test
    void shouldPreviewWhatASubmissionWouldStoreAndStoreNothing() {
        var draft = draft(UUID.randomUUID(), "Return the cup");

        var preview = Objects.requireNonNull(post(asker, PREVIEWS, draft)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());

        assertThat(preview.path("elements")).hasSize(1);
        assertThat(preview.toString()).contains("Return the cup");
        assertThat(rows.boards(workspace())).isZero();
        assertThat(rows.versions(workspace())).isZero();
    }

    @Test
    void shouldAnswerTheStoredVersionForTheSameKeyAndForTheSameBytes() {
        UUID source = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        var stored = submitted(asker, draft(source, "Return the cup"), key, HttpStatus.CREATED);

        assertThat(stored.created()).isTrue();
        assertThat(stored.expiresAt())
                .isEqualTo(stored.capturedAt()
                        .atZone(ZoneOffset.UTC)
                        .plusMonths(24)
                        .toInstant());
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
        var late = submitted(asker, draft(source, "Return the cup"), key, HttpStatus.OK);
        assertThat(late.versionId()).as("a late repeat, after a newer version").isEqualTo(stored.versionId());
        assertThat(rows.versions(workspace())).isEqualTo(2);
        assertThat(rows.boards(workspace()))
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
    void shouldKeepOneBoardForTheVersionsOfTwoMembersWithItsKey() {
        UUID source = UUID.randomUUID();
        var other = person("board-other", WorkspaceRole.MEMBER);
        choose(other, "CLOUD");
        var mine = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        var theirs = submitted(other, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        assertThat(theirs.versionId()).isNotEqualTo(mine.versionId());
        assertThat(rows.boards(workspace())).isEqualTo(1);
        assertThat(rows.versions(workspace())).isEqualTo(2);
    }

    // --- The review
    // ---------------------------------------------------------------------------------------------------

    @Test
    void shouldStartTheReviewLaterWhenTheHostStoppedAfterStoring() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        assertThat(reviews()).as("a submission asks for no review").isEmpty();

        var started = started(asker, stored.versionId());

        assertThat(jdbc.queryForMap(
                        "SELECT kind, version_kind, audience, item_version, origin, requested_by_id"
                                + " FROM review WHERE id = ?",
                        started))
                .containsEntry("kind", "ITEM")
                .containsEntry("version_kind", "SUBMITTED_VERSION")
                .containsEntry("audience", "BOARD")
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

        var answers = together(() -> ask(asker, stored.versionId(), WORKFLOW)
                .expectBody(JsonNode.class)
                .returnResult()
                .getStatus()
                .value());

        assertThat(answers)
                .as("the second request waits for the first and gets its review")
                .containsExactly(200, 200);
        assertThat(reviews()).hasSize(1);
        assertThat(reviews()).containsExactly(started(asker, stored.versionId()));
    }

    /** Hephaestus's reads for one person have no rule about boards, because a board review has nobody to be about. */
    @Test
    void shouldFreezeNoPersonInTheAssignmentOfABoardReview() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        UUID review = started(asker, stored.versionId());

        assertThat(jdbc.queryForList("SELECT account_id FROM review_person WHERE review_id = ?", Long.class, review))
                .isEmpty();
    }

    /** A review that ended without the whole answer does not keep the member from asking again. */
    @ParameterizedTest
    @CsvSource({"FAILED, EXECUTION_FAILED", "PARTIAL, EXECUTION_INCOMPLETE", "CANCELLED, CONTRACT_CHANGED"})
    void shouldStartANewReviewWhenTheEarlierOneEndedWithoutTheWholeAnswer(String status, String reason) {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID first = started(asker, stored.versionId());
        end(first, status, reason);

        UUID second = started(asker, stored.versionId());

        assertThat(second).isNotEqualTo(first);
        assertThat(started(asker, stored.versionId()))
                .as("a repeat while it runs")
                .isEqualTo(second);
        end(second, "COMPLETE", null);
        assertThat(started(asker, stored.versionId())).as("a complete review").isEqualTo(second);
        assertThat(reviews()).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void shouldRefuseAWorkflowThatCannotReviewABoardAndStartNothing() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        String ofPullRequests = workflow("pull-request", "pull_request", "author");

        assertThat(refusal(ask(asker, stored.versionId(), WORKFLOW, ofPullRequests)))
                .isEqualTo("review.refused.practices-not-eligible");
        problem(ask(asker, stored.versionId()), HttpStatus.BAD_REQUEST);
        assertThat(reviews()).isEmpty();
    }

    @Test
    void shouldShowTheFeedbackAndTheChecksAndNameEachCitedElement() {
        UUID source = UUID.randomUUID();
        var draft = new HashMap<>(draft(source, "Return the cup"));
        // The place that an answer cites is the section around the note.
        var document = BoardStorageData.document("Return the cup")
                .replace("\"parent\":null", "\"parent\":\"1:1\"")
                .replace(
                        "\"elements\":[",
                        "\"elements\":[{\"id\":\"1:1\",\"kind\":\"section\",\"parent\":null,\"name\":\"Refill\"},");
        draft.put("document", Base64.getEncoder().encodeToString(document.getBytes(StandardCharsets.UTF_8)));
        var stored = submitted(asker, draft, UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);
        UUID finding = BoardAnswerRows.findingVersionOf(review);
        long board = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM captured_work WHERE source_key = ?", Long.class, source));
        UUID feedback = new BoardReviewRows(JdbcClient.create(jdbc))
                .boardFeedback(workspace(), board, review, "Say who returns the cups.", finding);

        var shown = read(asker, board(source, review), HostBoardReviewDTO.class);

        assertThat(shown.review().closed()).isTrue();
        var reference = (ProviderReference.Visible) shown.review().reference();
        assertThat(reference.id()).isEqualTo(Long.toString(board));
        assertThat(reference.origin().sourceKey()).isEqualTo("submission:FIGMA");
        assertThat(reference.toString()).doesNotContain(source.toString());
        assertThat(shown.review().feedback()).satisfies(written -> {
            var text = Objects.requireNonNull(written);
            assertThat(text.feedbackId()).isEqualTo(feedback);
            assertThat(text.text()).isEqualTo("Say who returns the cups.");
            assertThat(text.findingVersionIds()).containsExactly(finding);
        });
        assertThat(shown.checksText()).isNull();
        assertThat(shown.checks()).singleElement().satisfies(check -> {
            assertThat(check.outcome()).isEqualTo(HostBoardReviewDTO.Outcome.NOT_MET);
            assertThat(check.citations())
                    .containsExactly(new HostBoardCitationDTO(BoardStorageData.ELEMENT, "Sticky note"));
        });
        assertThat(shown.findings()).singleElement().satisfies(one -> {
            assertThat(one.findingVersionId()).isEqualTo(finding);
            assertThat(one.severity()).isEqualTo(HostBoardReviewDTO.Severity.MAJOR);
            assertThat(one.statement()).isEqualTo("Name who returns the cups");
            assertThat(one.checkIds()).containsExactly(BoardAnswerRows.answerOf(review));
            assertThat(one.citations())
                    .containsExactly(new HostBoardCitationDTO(BoardStorageData.ELEMENT, "Sticky note"));
        });
        assertThat(read(
                                asker,
                                board(source, review) + "/checks/" + BoardAnswerRows.answerOf(review) + "/evidence/0",
                                JsonNode.class)
                        .toString())
                .as("the place on the board that the answer cites")
                .contains("Return the cup");
        assertThat(reviewsOfBoard(asker, source)).containsExactly(review);

        // Switching board reviews off stops new ones only.
        rows.takesBoardReviews(course, false);
        assertThat(read(asker, board(source, review), HostBoardReviewDTO.class).review())
                .isEqualTo(shown.review());

        rows.expire(stored.versionId());

        problem(get(asker, board(source, review)), HttpStatus.NOT_FOUND);
        assertThat(reviewsOfBoard(asker, source)).isEmpty();
    }

    @Test
    void shouldSayWhatTheReviewDidNotRead() {
        UUID source = UUID.randomUUID();
        var draft = new HashMap<>(draft(source, "Return the cup"));
        var document = BoardStorageData.document("Return the cup")
                .replace(
                        "\"limitations\":[]",
                        "\"limitations\":[{\"code\":\"IMAGE\",\"count\":2,\"nodeTypes\":{\"RECTANGLE\":2}}]");
        draft.put("document", Base64.getEncoder().encodeToString(document.getBytes(StandardCharsets.UTF_8)));
        UUID partly = observed(submitted(asker, draft, UUID.randomUUID(), HttpStatus.CREATED));
        UUID whole = observed(submitted(asker, draft(source, "Another text"), UUID.randomUUID(), HttpStatus.CREATED));

        assertThat(read(asker, board(source, partly), HostBoardReviewDTO.class).notReadText())
                .isEqualTo("Images were not read.");
        assertThat(read(asker, board(source, whole), HostBoardReviewDTO.class).notReadText())
                .isNull();
    }

    @Test
    void shouldHideFeedbackThatRestsOnAnExpiredEarlierVersion() {
        UUID source = UUID.randomUUID();
        var earlier = submitted(asker, draft(source, "First board"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID earlierReview = observed(earlier);
        var later = submitted(asker, draft(source, "Second board"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(later);
        long board = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM captured_work WHERE source_key = ?", Long.class, source));
        new BoardReviewRows(JdbcClient.create(jdbc))
                .boardFeedback(
                        workspace(),
                        board,
                        review,
                        "Feedback from the first board.",
                        BoardAnswerRows.findingVersionOf(earlierReview));

        assertThat(read(asker, board(source, review), HostBoardReviewDTO.class)
                        .review()
                        .feedback())
                .isNotNull();
        rows.expire(earlier.versionId());
        assertThat(read(asker, board(source, review), HostBoardReviewDTO.class)
                        .review()
                        .feedback())
                .isNull();
    }

    @Test
    void shouldKeepTheReviewOfEachVersionOfTheBoard() {
        UUID source = UUID.randomUUID();
        var first = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID ofFirst = observed(first);
        var second = submitted(asker, draft(source, "Another text"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID ofSecond = observed(second);

        assertThat(rows.boards(workspace())).isEqualTo(1);
        assertThat(ofSecond).isNotEqualTo(ofFirst);
        assertThat(reviewsOfBoard(asker, source)).containsExactlyInAnyOrder(ofFirst, ofSecond);
        for (UUID review : List.of(ofFirst, ofSecond))
            assertThat(read(asker, board(source, review), HostBoardReviewDTO.class)
                            .checks())
                    .hasSize(1);
    }

    @Test
    void shouldLeaveOutAReviewWhoseVersionIsPastItsExpiry() {
        UUID source = UUID.randomUUID();
        var first = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID ofFirst = observed(first);
        var second = submitted(asker, draft(source, "Another text"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID ofSecond = observed(second);

        rows.expire(first.versionId());

        assertThat(reviewsOfBoard(asker, source)).containsExactly(ofSecond);
        problem(get(asker, board(source, ofFirst)), HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldShowNoReviewOfABoardWhileARestrictionHoldsItsSender() {
        UUID source = UUID.randomUUID();
        var sender = person("restricted-sender", WorkspaceRole.MEMBER);
        choose(sender, "CLOUD");
        var stored = submitted(sender, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);
        String key = "sender-" + sender.account();
        long provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(identityProviders).getId());
        jdbc.update(
                "INSERT INTO identity (account_id, server_id, provider_user_key, linked_via)"
                        + " VALUES (?, ?, ?, 'MANUAL')",
                sender.account(),
                provider,
                key);

        restrictions.erase(provider, key, "");

        assertThat(reviewsOfBoard(asker, source)).isEmpty();
        problem(get(asker, board(source, review)), HttpStatus.NOT_FOUND);
    }

    // --- Who reads
    // ----------------------------------------------------------------------------------------------------

    @Test
    void shouldShowTheReviewToEveryCurrentMemberWithTheBoardsKeyAndToNobodyWithAnother() {
        UUID source = UUID.randomUUID();
        var stored = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);
        UUID otherBoard = UUID.randomUUID();
        submitted(asker, draft(otherBoard, "Another board"), UUID.randomUUID(), HttpStatus.CREATED);
        var unknownReview = stable(problem(get(asker, board(source, UUID.randomUUID())), HttpStatus.NOT_FOUND));
        var result = read(asker, board(source, review), HostBoardReviewDTO.class)
                .checks()
                .getFirst()
                .checkId();
        var unknownVersion = refusal(ask(asker, UUID.randomUUID(), WORKFLOW));

        for (var role : List.of(WorkspaceRole.MEMBER, WorkspaceRole.ADMIN)) {
            var other = person("board-reader", role);
            choose(other, "CLOUD");
            assertThat(reviewsOfBoard(other, source)).as("%s", role).containsExactly(review);
            assertThat(read(other, board(source, review), HostBoardReviewDTO.class)
                            .checks())
                    .as("%s", role)
                    .hasSize(1);
            for (UUID wrongKey : List.of(UUID.randomUUID(), otherBoard)) {
                assertThat(reviewsOfBoard(other, wrongKey)).as("%s", role).isEmpty();
                get(other, board(wrongKey, review) + "/checks/" + result + "/evidence/0")
                        .expectStatus()
                        .isOk()
                        .expectHeader()
                        .valueEquals(HttpHeaders.CACHE_CONTROL, "no-store")
                        .expectBody()
                        .jsonPath("$.kind")
                        .isEqualTo("UNAVAILABLE");
                assertThat(stable(problem(get(other, board(wrongKey, review)), HttpStatus.NOT_FOUND)))
                        .as("%s", role)
                        .isEqualTo(unknownReview);
            }
            assertThat(refusal(ask(other, stored.versionId(), WORKFLOW)))
                    .as("a review of another member's version for %s", role)
                    .isEqualTo(unknownVersion);
        }
        assertThat(reviews()).containsExactly(review);
    }

    @Test
    void shouldShowNothingOfTheBoardToAMemberOfAnotherWorkspaceOnly() {
        UUID source = UUID.randomUUID();
        var stored = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(stored);
        var elsewhere = data.scenario().workspace();
        String cookie = host.signIn("board-elsewhere");
        long account = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(elsewhere, account, WorkspaceRole.ADMIN);
        var outsider = new Person(account, host.pair(cookie).accessToken());
        String there = "/workspaces/" + elsewhere.getWorkspaceSlug() + "/host/boards/" + source + REVIEWS;

        assertThat(read(outsider, there, JsonNode.class)).isEmpty();
        problem(get(outsider, there + "/" + review), HttpStatus.NOT_FOUND);
        var result = read(asker, board(source, review), HostBoardReviewDTO.class)
                .checks()
                .getFirst()
                .checkId();
        get(outsider, there + "/" + review + "/checks/" + result + "/evidence/0")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("UNAVAILABLE");
        for (var route : List.of(path("/boards/" + source + REVIEWS), board(source, review)))
            assertThat(problem(get(outsider, route), HttpStatus.NOT_FOUND))
                    .containsEntry("type", ProblemType.UNKNOWN_WORKSPACE.uri().toString());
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
                stable(problem(get(stranger, "/workspaces/no-such-workspace/host/workflows"), HttpStatus.NOT_FOUND));

        assertThat(unknown)
                .containsEntry("type", ProblemType.UNKNOWN_WORKSPACE.uri().toString());
        for (var reader : List.of(asker, stranger)) {
            var draft = draft(source, "Return the cup");
            for (var refused : Map.of(
                            "workflows", get(reader, path("/workflows")),
                            "review", get(reader, board(source, review)),
                            "reviews of the board", get(reader, path("/boards/" + source + REVIEWS)),
                            "preview", post(reader, PREVIEWS, draft),
                            "submission", submit(reader, draft, UUID.randomUUID()),
                            "request", ask(reader, stored.versionId(), WORKFLOW))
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
                "none, review.refused.no-ai-choice, NO_AI_CHOICE, Choose it in your settings",
                "NO_AI, review.refused.own-ai-choice, OWN_AI_CHOICE, Your AI choice allows no AI model",
                "IN_HOUSE_ONLY, review.refused.no-allowed-ai, OWN_AI_CHOICE, Your AI choice allows no AI model"
            })
    void shouldStartNothingWhenTheRequestersChoiceAllowsNoModelOfTheWorkspace(
            @Nullable String choice, String reason, ProblemType captureRefusal, String captureText) {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        choose(asker, choice);

        assertTakesNoBoard(captureRefusal, captureText);
        assertThat(refusal(ask(asker, stored.versionId(), WORKFLOW))).isEqualTo(reason);
        assertThat(reviews()).isEmpty();

        choose(asker, "CLOUD");
        assertThat(started(asker, stored.versionId())).isNotNull();
    }

    /** The model that runs the board reviews of the workspace is ready, but nobody declared who operates it. */
    @Test
    void shouldTakeNoBoardAndStartNoReviewForCloudWhileOnlyAnUndeclaredModelIsReady() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        turnOffTheReviewModels();
        undeclaredModel();

        assertTakesNoBoard(ProblemType.OWN_AI_CHOICE, "Your AI choice allows no AI model");
        assertThat(refusal(ask(asker, stored.versionId(), WORKFLOW))).isEqualTo("review.refused.no-allowed-ai");
        assertThat(reviews()).isEmpty();
    }

    /** An outage says nothing about the choice, so a retry of the request can pass. */
    @Test
    void shouldAnswerAnOutageWhenNoReviewModelIsReady() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        turnOffTheReviewModels();

        problem(ask(asker, stored.versionId(), WORKFLOW), HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(reviews()).isEmpty();
        post(asker, PREVIEWS, draft(UUID.randomUUID(), "Another board"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldTakeNoBoardAndStartNoReviewWhileTheWorkspaceTakesNoBoardReviews() {
        var stored =
                submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        rows.takesBoardReviews(course, false);

        assertTakesNoBoard(ProblemType.BOARD_REVIEWS_OFF, "does not take board reviews");
        assertThat(refusal(ask(asker, stored.versionId(), WORKFLOW))).isEqualTo("review.refused.board-reviews-off");
        assertThat(reviews()).isEmpty();
        assertThat(rows.versions(workspace())).isEqualTo(1);
    }

    /** The list of workspaces says {@code boardReviews: false} for the same switches. */
    @ParameterizedTest
    @ValueSource(strings = {"practices_enabled", "practice_review_request_enabled"})
    void shouldTakeNoBoardWhileTheWorkspaceReviewsNothingOnRequest(String setting) {
        jdbc.update("UPDATE workspace SET " + setting + " = false WHERE id = ?", workspace());

        assertThat(read(asker, "/host/workspaces", JsonNode.class)
                        .get(0)
                        .path("boardReviews")
                        .asBoolean())
                .isFalse();
        assertTakesNoBoard(ProblemType.BOARD_REVIEWS_OFF, "does not take board reviews");
        assertThat(rows.boards(workspace())).isZero();
    }

    @Test
    void shouldAcceptBothBoardsRegardlessOfWhatTheSenderStoredElsewhere() throws Exception {
        var elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());
        rows.stored(elsewhere, asker.account(), 20L * 1024 * 1024);
        var drafts = List.of(draft(UUID.randomUUID(), "Board 1"), draft(UUID.randomUUID(), "Board 2"));

        var statuses = together(drafts.stream()
                .<Callable<Integer>>map(draft -> () -> submit(asker, draft, UUID.randomUUID())
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getStatus()
                        .value())
                .toList());

        assertThat(statuses).containsExactly(201, 201);
        assertThat(rows.versions(workspace())).isEqualTo(2);
        var asPart = new HashMap<>(drafts.getFirst());
        asPart.put("extent", CapturedExtent.PART_OF_PAGE.name());
        post(asker, PREVIEWS, asPart).expectStatus().isOk().expectBody(Void.class);
        submitted(asker, asPart, UUID.randomUUID(), HttpStatus.CREATED);
    }

    // --- The delete
    // ---------------------------------------------------------------------------------------------------

    @Test
    void shouldDeleteEveryVersionThatTheMemberSentAndKeepTheVersionsOfOthers() {
        UUID source = UUID.randomUUID();
        var other = person("board-other", WorkspaceRole.MEMBER);
        choose(other, "CLOUD");
        var first = submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        UUID review = observed(first);
        submitted(asker, draft(source, "Another text"), UUID.randomUUID(), HttpStatus.CREATED);
        long export = readyExport(asker);

        delete(other, source);
        delete(asker, UUID.randomUUID());
        assertThat(rows.versions(workspace())).as("nothing of the asker's went").isEqualTo(2);
        assertThat(exportStatus(export)).isEqualTo("READY");

        submitted(other, draft(source, "Their text"), UUID.randomUUID(), HttpStatus.CREATED);
        delete(asker, source);

        assertThat(rows.versions(workspace())).as("the other member's version").isEqualTo(1);
        assertThat(exportStatus(export)).as("an export from before the delete").isEqualTo("EXPIRED");
        problem(get(asker, board(source, review)), HttpStatus.NOT_FOUND);
        assertThat(refusal(ask(asker, first.versionId(), WORKFLOW)))
                .isEqualTo(refusal(ask(asker, UUID.randomUUID(), WORKFLOW)));

        delete(asker, source);
        submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        assertThat(rows.versions(workspace())).isEqualTo(2);
    }

    @Test
    void shouldDeleteTheBoardOfAPersonWhoLeftTheWorkspace() {
        UUID source = UUID.randomUUID();
        submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        memberships.leave(workspace(), asker.account());

        delete(asker, source);

        assertThat(rows.versions(workspace())).isZero();
    }

    @Test
    void shouldDeleteTheSameBoardInEachWorkspaceThatHoldsItAndNoOtherBoard() {
        UUID source = UUID.randomUUID();
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());
        rows.stored(source, elsewhere, asker.account(), 100);
        rows.stored(elsewhere, asker.account(), 100);
        submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);

        delete(asker, source);

        assertThat(rows.versions(workspace())).isZero();
        assertThat(rows.versions(elsewhere)).as("the other board stays").isEqualTo(1);
    }

    /**
     * The purge holds the workspace and has deleted the board, and it still has to change the account when it deletes
     * the membership. A delete that held the account while it waited for the board would stop both.
     */
    @Test
    void shouldWaitForAPurgeOfTheWorkspaceBeforeADeleteLocksTheAccount() {
        UUID source = UUID.randomUUID();
        submitted(asker, draft(source, "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED);
        var act = actOf(asker);

        var met = meetings.meet(
                Tx.stopping(
                        () -> purgeIdle(lifecycle, course.getWorkspaceSlug()).getStatus(),
                        "person_row_sweep('WORKSPACE_PURGE'"),
                Tx.running(() -> {
                    captures.delete(act, source);
                    return "deleted";
                }));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
        assertThat(met.second()).isEqualTo("deleted");
        assertThat(rows.versions(workspace())).isZero();
        assertThat(rows.boards(workspace())).isZero();
    }

    // --- The end
    // ------------------------------------------------------------------------------------------------------

    @Test
    void shouldLeaveNoCaptureAndNoCheckOnceTheWorkspaceIsPurged() {
        observed(submitted(asker, draft(UUID.randomUUID(), "Return the cup"), UUID.randomUUID(), HttpStatus.CREATED));
        assertThat(rows.versions(workspace())).isEqualTo(1);

        purgeIdle(lifecycle, course.getWorkspaceSlug());

        assertThat(rows.versions(workspace())).isZero();
        assertThat(rows.boards(workspace())).isZero();
        for (var table : List.of("public.review_check", "reviews.review_check", "reviews.finding", "reviews.evidence"))
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT count(*) FROM " + table + " WHERE workspace_id = ?",
                                    Long.class,
                                    workspace()))
                    .as(table)
                    .isZero();
    }

    /** One board has a version of each of two members, the other only of the member who is erased. */
    @Test
    void shouldLeaveNoTextOfAnErasedPersonInAnyBoardAndKeepTheOtherMembersVersion() {
        String erased = "Words of the erased person";
        String kept = "Words of the other member";
        var other = person("board-other", WorkspaceRole.MEMBER);
        choose(other, "CLOUD");
        UUID shared = UUID.randomUUID();
        var mine = submitted(asker, titled(shared, erased), UUID.randomUUID(), HttpStatus.CREATED);
        var theirs = submitted(other, titled(shared, kept), UUID.randomUUID(), HttpStatus.CREATED);
        var alone = submitted(asker, titled(UUID.randomUUID(), erased), UUID.randomUUID(), HttpStatus.CREATED);
        observed(mine, erased);
        observed(alone, erased);
        long sharedBoard = boardOf(mine);
        long ownBoard = boardOf(alone);
        assertThat(tablesWith(erased))
                .contains(
                        "public.captured_version",
                        "reviews.review_check",
                        "reviews.finding_version",
                        "reviews.evidence");

        eraseAccount(asker.account());

        assertThat(tablesWith(erased)).isEmpty();
        assertThat(tablesWith(kept)).contains("public.captured_version");
        assertThat(rows.versions(workspace())).isEqualTo(1);
        assertThat(boardOf(theirs)).isEqualTo(sharedBoard);

        versions.deleteDue();

        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(owner.queryForList("SELECT id FROM captured_work WHERE workspace_id = ?", Long.class, workspace()))
                .as("a board without a version goes, a board of another member stays")
                .containsExactly(sharedBoard);
        // The item stays as the number that a review names. It says nothing about the board or a person.
        assertThat(owner.queryForList("""
                        SELECT i.submission_id FROM item i
                        WHERE i.workspace_id = ? AND i.kind = 'figma.board'
                          AND i.submission_id IN (?, ?)
                          AND i.server_id IS NULL AND i.source_tool IS NULL AND i.native_id IS NULL
                          AND public.acting_connection(i.workspace_id,i.id) IS NULL
                          AND NOT EXISTS (SELECT FROM item_connection c
                                          WHERE c.workspace_id = i.workspace_id AND c.item_id = i.id)
                        """, Long.class, workspace(), sharedBoard, ownBoard))
                .containsExactlyInAnyOrder(sharedBoard, ownBoard);
    }

    @Test
    void shouldAnswerAPreflightFromThePluginsOriginForEachRoute() {
        for (var route : Map.of(
                        "/host/captures/" + UUID.randomUUID(),
                        "DELETE",
                        "/host/workspaces",
                        "GET",
                        path("/workflows"),
                        "GET",
                        path(PREVIEWS),
                        "POST",
                        path(SUBMISSIONS),
                        "POST",
                        path(REVIEWS),
                        "POST",
                        path("/boards/" + UUID.randomUUID() + REVIEWS),
                        "GET",
                        board(UUID.randomUUID(), UUID.randomUUID()),
                        "GET",
                        board(UUID.randomUUID(), UUID.randomUUID()) + "/checks/" + UUID.randomUUID() + "/evidence/0",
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

    /** The person's own act, for a call that a test makes without a request. */
    private static PersonAct actOf(Person person) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(Long.toString(person.account()))
                .jti(UUID.randomUUID().toString())
                .build()));
        SecurityContextHolder.setContext(context);
        try {
            return PersonAct.fromPrincipal();
        } finally {
            SecurityContextHolder.clearContext();
        }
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

    private void undeclaredModel() {
        String slug = "review-undeclared-" + workspace();
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        var binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setInstanceModel(models.save(LlmCatalogTestFixtures.model(connection, slug, "test-model")));
        bindings.saveAndFlush(binding);
    }

    private void turnOffTheReviewModels() {
        jdbc.update(
                "UPDATE workspace_model_assignment SET enabled = false"
                        + " WHERE workspace_id = ? AND purpose = 'PRACTICE_REVIEW'",
                workspace());
    }

    /** A Workflow in use for {@code item}. It asks about the holder of {@code role}, or about the work. */
    private String workflow(String key, String item, @Nullable String role, String... required) {
        published.use(
                workspace(),
                PublishedCriteria.InUse.builder()
                        .workflow(key)
                        .item(item)
                        .role(role)
                        .required(List.of(required))
                        .build());
        return key;
    }

    private static Map<String, Object> draft(UUID source, String text) {
        return draft(source, text, CapturedExtent.WHOLE_PAGE.name());
    }

    private static Map<String, Object> draft(UUID source, String text, Object extent) {
        return Map.of(
                "extent",
                extent,
                "kind",
                "figma.board",
                "normalizer",
                "figma-selection/1",
                "document",
                Base64.getEncoder()
                        .encodeToString(BoardStorageData.document(text).getBytes(StandardCharsets.UTF_8)),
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

    private WebTestClient.ResponseSpec ask(Person person, UUID version, String... workflows) {
        return post(person, REVIEWS, Map.of("versionId", version, "workflows", List.of(workflows)));
    }

    private UUID started(Person person, UUID version) {
        return Objects.requireNonNull(ask(person, version, WORKFLOW)
                        .expectStatus()
                        .isOk()
                        .expectBody(HostBoardReviewStartedDTO.class)
                        .returnResult()
                        .getResponseBody())
                .reviewId();
    }

    private void delete(Person person, UUID source) {
        http.delete()
                .uri("/host/captures/" + source)
                .headers(headers -> headers.setBearerAuth(person.token()))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    /**
     * Neither a preview nor a submission takes a board now, for {@code reason} and with a text that says {@code text},
     * and nothing more is stored.
     */
    private void assertTakesNoBoard(ProblemType reason, String text) {
        long before = rows.versions(workspace());
        var next = draft(UUID.randomUUID(), "Another board");
        for (var refused : List.of(post(asker, PREVIEWS, next), submit(asker, next, UUID.randomUUID())))
            assertThat(problem(refused, HttpStatus.CONFLICT))
                    .containsEntry("type", reason.uri().toString())
                    .containsEntry("reason", reason.name())
                    .hasEntrySatisfying(
                            "detail",
                            detail -> assertThat(String.valueOf(detail)).contains(text));
        assertThat(rows.versions(workspace())).isEqualTo(before);
    }

    /** An export of the person that is ready to download. */
    private static long readyExport(Person person) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        ReadyExportFence.CTE + "INSERT INTO account_export(account_id, status, expires_at, payload)"
                                + " SELECT ?, 'READY', now() + interval '1 day', '\\x01' FROM fence RETURNING id",
                        Long.class,
                        person.account(),
                        person.account()));
    }

    private static @Nullable String exportStatus(long export) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("SELECT status FROM account_export WHERE id = ?", String.class, export);
    }

    /** Ends the review as its runtime would. */
    private void end(UUID review, String status, @Nullable String reason) {
        transactions.executeWithoutResult(transaction -> {
            // The guards of a review's life refuse a fixture that skips its states.
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET status = ?, stop_reason = ?, completed_at = now() WHERE id = ?",
                    status,
                    reason,
                    review);
        });
    }

    /** The asker's closed review of the version, with one check. */
    private UUID observed(HostCapturedVersionDTO version) {
        return observed(version, "Name who returns the cups");
    }

    /** The same, with {@code words} as its quote and its feedback. */
    private UUID observed(HostCapturedVersionDTO version, String words) {
        var result = rows.check(
                scenario,
                asker.account(),
                rows.item(course, boardOf(version)),
                version.versionId(),
                words,
                Instant.now());
        return result.getReviewId();
    }

    private static long boardOf(HostCapturedVersionDTO version) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("SELECT work_id FROM captured_version WHERE id = ?", Long.class, version.versionId()));
    }

    /** A draft with {@code words} as its title and its one element. */
    private static Map<String, Object> titled(UUID source, String words) {
        var draft = new HashMap<>(draft(source, words));
        draft.put("title", words);
        return draft;
    }

    private void eraseAccount(long account) {
        var administrator = new Account("Erasure administrator");
        administrator.setOrganizationAdmin(true);
        long admin = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID request = personData.preview(admin, account, List.of()).request().getId();
        personData.requestErasure(request, admin, true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** Every table of the database with a row that holds {@code words}, as text or as the bytes of a document. */
    private static List<@Nullable String> tablesWith(String words) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        String bytes = HexFormat.of().formatHex(words.getBytes(StandardCharsets.UTF_8));
        String search = owner
                .queryForList(
                        "SELECT format('SELECT %L WHERE EXISTS (SELECT FROM %I.%I t WHERE strpos(t::text, ''%s'') > 0"
                                + " OR strpos(t::text, ''%s'') > 0)', n.nspname || '.' || c.relname, n.nspname, c.relname,"
                                + " ?, ?) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
                                + " WHERE c.relkind = 'r' AND n.nspname NOT IN ('pg_catalog', 'information_schema')",
                        String.class, words, bytes)
                .stream()
                .collect(Collectors.joining(" UNION ALL "));
        return owner.queryForList(search, String.class);
    }

    /** The label code of a refused review request. */
    private static String refusal(WebTestClient.ResponseSpec response) {
        var refused = problem(response, HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused)
                .containsEntry("type", ProblemType.REVIEW_REFUSED.uri().toString());
        return String.valueOf(((Map<?, ?>) Objects.requireNonNull(refused.get("label"))).get("code"));
    }

    /** The reviews of the workspace's boards. */
    private List<@Nullable UUID> reviews() {
        return jdbc.queryForList(
                "SELECT v.id FROM review v JOIN item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                        + " WHERE v.workspace_id = ? AND i.kind = 'figma.board'",
                UUID.class,
                workspace());
    }

    private static <T> List<T> together(Callable<T> call) throws Exception {
        return together(List.of(call, call));
    }

    /** The answers in the order of the calls. */
    private static <T> List<T> together(List<Callable<T>> both) throws Exception {
        var start = new CyclicBarrier(both.size());
        try (var pool = Executors.newFixedThreadPool(both.size())) {
            var calls = new ArrayList<Callable<T>>();
            for (var call : both)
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

    private String board(UUID source, UUID review) {
        return path("/boards/" + source + REVIEWS + "/" + review);
    }

    private List<UUID> reviewsOfBoard(Person person, UUID source) {
        return read(person, path("/boards/" + source + REVIEWS), JsonNode.class)
                .valueStream()
                .map(one -> UUID.fromString(one.path("reviewId").asString()))
                .toList();
    }

    private String path(String operation) {
        return "/workspaces/" + course.getWorkspaceSlug() + "/host" + operation;
    }

    private long workspace() {
        return Objects.requireNonNull(course.getId());
    }
}
