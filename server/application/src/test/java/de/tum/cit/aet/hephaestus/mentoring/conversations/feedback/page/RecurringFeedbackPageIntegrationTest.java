package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.RecurringFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Text;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingAnnouncements;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Output;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A person reads the whole card of recurring feedback, answers it, and closes it with clean work. */
@OwnerScope.StoredOwnerOperation
class RecurringFeedbackPageIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    private static final String CRITERION = """
          {"key":"gives-reason","question":"Does the description give the reason?",
           "expectation":"A description gives the reason.","instructions":"Judge the description.",
           "subject":"comment","responsible":{"scope":"SUBJECT","role":"author"},
           "basis":[{"kind":"PRACTICE","practice":"the-practice"}],"learning":["the-practice"],"form":"RUBRIC","options":[
             {"key":"no","label":"No reason","description":"It does not.","interpretation":"NOT_MET"},
             {"key":"yes","label":"Reason given","description":"It does.","interpretation":"MET"}]}
        """;
    private static final RunAnswers.Place PLACE = new RunAnswers.Place("comment", "1");
    private static final String TEXT = "Changes the parser.";
    private static final String LIST = "{\"request\":{\"op\":\"list\"}}";

    @Autowired
    private ReviewAdmission reviewAdmission;

    @Autowired
    private FindingAnnouncements announcements;

    @Autowired
    private CriterionAnswers answers;

    @Autowired
    private DueRecurringFeedback due;

    @Autowired
    private RecurringFeedbackRows rows;

    @Autowired
    private CheckRetentionService retention;

    @Autowired
    private Retention history;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient http;

    @Autowired
    private List<SessionCallbacks> sessions;

    @Autowired
    private TogetherCalls together;

    @Autowired
    private ObjectMapper json;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final Instant start = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
    private Scenario scenario;
    private long workspace;
    private long account;
    private long person;
    private PublishedCriteria.Published workflow;
    private String token;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        publish(1, CRITERION);
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", account);
        jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(),%s WHERE workspace_id=?
                """.formatted(WITH_CURRENT_ACCESS), workspace);
        person = inWorkspace(() -> Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id)
                SELECT server_id,provider_user_key,provider_team_id FROM identity WHERE account_id=?
                ON CONFLICT (server_id,provider_user_key,provider_team_id) DO UPDATE SET server_id=excluded.server_id
                RETURNING id
                """, Long.class, account)));
        token = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldShowTheWholeCardUntilThreePiecesOfWorkComeBackClean() {
        var card = cardAboutThreePullRequests();

        var shown = onlyCard(token);
        assertThat(shown.path("kind").asString()).isEqualTo("FEEDBACK");
        assertThat(shown.path("id").asString()).isEqualTo(card.id().toString());
        assertThat(shown.path("headline").asString()).isEqualTo("Say why you change something");
        assertThat(shown.path("body").asString()).isEqualTo("Three pull requests say what changes and not why.");
        assertThat(shown.path("nextStep").asString()).isEqualTo("start the description with the reason.");
        assertThat(shown.path("practiceSlug").asString())
                .isEqualTo(scenario.practice().key());
        assertThat(shown.path("name").asString()).isEqualTo(scenario.practice().name());
        assertThat(shown.path("evidence")).hasSize(3);
        assertThat(shown.path("evidence").get(0).path("summary").asString())
                .isEqualTo("The description gives no reason.");
        assertThat(shown.path("evidence")
                        .valueStream()
                        .map(one -> Instant.parse(one.path("recordedAt").asString()))
                        .toList())
                .as("the newest work first")
                .isSortedAccordingTo((one, other) -> other.compareTo(one));
        assertThat(shown.path("readAt").isNull()).isFalse();
        assertThat(shown.path("cleanNeeded").asInt()).isEqualTo(3);
        assertThat(shown.path("cleanWork")).isEmpty();
        assertThat(shown.path("closedAt").isNull()).isTrue();
        assertThat(shown.path("comment").isNull()).isTrue();

        work("yes");
        work("yes");
        assertThat(onlyCard(token).path("cleanWork")).hasSize(2);
        assertThat(onlyCard(token).path("closedAt").isNull()).isTrue();
        work("yes");
        var resolved = onlyCard(token);
        assertThat(resolved.path("closedBy").asString()).isEqualTo("WORK");
        assertThat(resolved.path("closedAt").asString())
                .isEqualTo(resolved.path("cleanWork").get(2).path("recordedAt").asString());
        assertThat(resolved.path("readAt")).isEqualTo(shown.path("readAt"));
    }

    /** The text that Hephaestus writes rests on the work that stands, and a newer one takes the place of the open one. */
    @Test
    void shouldWriteTheCardOfTheSecondPieceOfWorkAndReplaceItWhenTheProblemReturns() {
        work("no");
        assertThat(due.due(workspace, account)).as("one piece of work").isEmpty();
        work("no");
        var first = write("The reason is missing");
        var shown = onlyCard(token);
        assertThat(shown.path("headline").asString()).isEqualTo("The reason is missing");
        assertThat(shown.path("evidence")).hasSize(2);

        work("no");
        work("no");
        assertThat(due.due(workspace, account))
                .as("fourteen days have not passed")
                .isEmpty();
        jdbc.update("""
                UPDATE recurring_feedback SET prepared_at=prepared_at-interval '15 days' WHERE workspace_id=?
                """, workspace);
        transactions.executeWithoutResult(_ -> {
            owners.keepWorkspaceJob(workspace);
            // The database refuses a change of a check, so this move into the past runs without its guard.
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update("""
                    UPDATE reviews.review_check SET recorded_at=recorded_at-interval '15 days' WHERE workspace_id=?
                        AND id IN (SELECT check_id FROM recurring_feedback_basis WHERE workspace_id=?)
                    """, workspace, workspace);
        });
        var second = write("The reason is missing again");
        assertThat(second).isNotEqualTo(first);
        assertThat(onlyCard(token).path("id").asString()).isEqualTo(second.toString());
        assertThat(onlyCard(token).path("evidence")).hasSize(2);
        assertThat(due.due(workspace, account)).isEmpty();
    }

    private UUID write(String headline) {
        var found = due.due(workspace, account);
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().name()).isEqualTo(scenario.practice().name());
        assertThat(found.getFirst().work())
                .hasSize(2)
                .allSatisfy(work -> assertThat(work.statements()).containsExactly("The description gives no reason."));
        var id = found.getFirst().id();
        var text = new Text(headline, "Two pull requests give no reason.", "Start with the reason.");
        // The second time is a repeated request.
        assertThat(due.save(workspace, account, id, text, Set.of())).isEmpty();
        assertThat(due.save(workspace, account, id, text, Set.of())).isEmpty();
        return id;
    }

    @Test
    void shouldTakeEachAnswerAndEachWayBack() throws Exception {
        var response = "/" + cardAboutThreePullRequests().id() + "/response";

        send(HttpMethod.PUT, token, response, Map.of("resolution", "ADDRESSED", "usefulness", "HELPFUL"));
        assertThat(onlyCard(token).path("closedBy").asString()).isEqualTo("DEVELOPER");

        // A disagreement is a dispute in the Reviews, and the rating stays with the card.
        var disagreement = Map.of("resolution", "DISAGREE", "usefulness", "HELPFUL", "comment", "The title says why.");
        // A page that does not name the current answer changes nothing.
        request(HttpMethod.PUT, token, response, disagreement).expectStatus().isEqualTo(HttpStatus.CONFLICT);
        assertThat(disputes()).isEmpty();
        var named = replacing(response, disagreement);
        send(HttpMethod.PUT, token, response, named);
        send(HttpMethod.PUT, token, response, named);
        var disagreed = onlyCard(token);
        assertThat(disagreed.path("closedBy").asString()).isEqualTo("DISAGREED");
        assertThat(disagreed.path("response").path("resolution").asString()).isEqualTo("DISAGREE");
        assertThat(disagreed.path("response").path("usefulness").asString()).isEqualTo("HELPFUL");
        assertThat(disagreed.path("response").path("comment").asString()).isEqualTo("The title says why.");
        assertThat(disputes()).containsExactly("The title says why.", "The title says why.", "The title says why.");

        // Quick clicks that change their mind leave one answer, never a mark beside a dispute.
        try (var clicks = Executors.newVirtualThreadPerTaskExecutor()) {
            var sent = new ArrayList<Future<?>>();
            for (int click = 0; click < 4; click++) {
                var body = click % 2 == 0 ? disagreement : Map.of("resolution", "ADDRESSED", "usefulness", "HELPFUL");
                sent.add(clicks.submit(() -> request(HttpMethod.PUT, token, response, replacing(response, body))
                        .expectStatus()
                        .value(status -> assertThat(status).isIn(200, 409))));
            }
            for (var click : sent) click.get();
        }
        assertThat(disputes()).hasSizeLessThanOrEqualTo(3);
        assertThat(mark() == null).isNotEqualTo(disputes().isEmpty());

        send(HttpMethod.PUT, token, response, replacing(response, Map.of("usefulness", "HELPFUL")));
        var open = onlyCard(token);
        assertThat(disputes()).isEmpty();
        assertThat(open.path("closedAt").isNull()).isTrue();
        assertThat(open.path("response").path("usefulness").asString()).isEqualTo("HELPFUL");

        send(HttpMethod.PUT, token, response, replacing(response, disagreement));
        send(HttpMethod.DELETE, token, response, null);
        assertThat(disputes()).isEmpty();
        assertThat(onlyCard(token).path("response").path("usefulness").isMissingNode())
                .isTrue();
    }

    /** The change as a page sends it that shows the current answer. */
    private Map<String, String> replacing(String response, Map<String, String> change) {
        var body = new HashMap<>(change);
        var shown = Objects.requireNonNull(request(HttpMethod.GET, token, response, null)
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody())
                .path("id");
        if (shown.isString()) body.put("replacesId", shown.asString());
        return body;
    }

    @ParameterizedTest
    @EnumSource(WorkspaceRole.class)
    void shouldGiveTheCardToNobodyElse(WorkspaceRole role) {
        var card = cardAboutThreePullRequests();
        var other = data.member(workspace);
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", other.getId());
        jdbc.update("""
                INSERT INTO identity(organization_id,account_id,server_id,provider_user_key,provider_team_id,linked_via)
                SELECT organization_id,?,server_id,'another-developer',provider_team_id,'MANUAL'
                FROM identity WHERE account_id=?
                """, other.getId(), account);
        assertThat(jdbc.update(
                        "UPDATE membership SET role=?,role_source='PERSON' WHERE workspace_id=? AND account_id=?",
                        role.name(),
                        workspace,
                        other.getId()))
                .isOne();
        var stranger = "mock-jwt-member-" + other.getId();
        assertThat(cards(stranger)).isEmpty();
        for (var method : List.of(HttpMethod.GET, HttpMethod.DELETE))
            request(method, stranger, "/" + card.id() + "/response", null)
                    .expectStatus()
                    .isNotFound();
        request(HttpMethod.PUT, stranger, "/" + card.id() + "/response", Map.of("resolution", "DISAGREE"))
                .expectStatus()
                .isNotFound();
        assertThat(disputes()).isEmpty();
    }

    /** Work that is no longer open to the person leaves no words that quote it. */
    @Test
    void shouldHideTheWordsWhenThePersonLosesTheWorkBehindThem() {
        cardAboutThreePullRequests();
        jdbc.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,
                    public_observation_at=NULL WHERE workspace_id=?
                """, workspace);
        assertThat(cards(token)).isEmpty();
    }

    /** The session and the nightly job call with no workspace of the test around them. */
    @Nested
    class WithoutTheWorkspaceOfTheTest {
        @Test
        @UnboundEntryPoint
        void shouldKeepTheAnswersOfAPersonWithoutAiOnTheirPageAndAwayFromTheirSession() {
            prepared(() -> {
                work("no");
                work("no");
                write("The reason is missing");
            });
            openSession();
            assertThat(session("checks", LIST).path("items")).hasSize(2);

            choose(account, "NO_AI");

            assertThat(onlyCard(token).path("evidence")).hasSize(2);
            for (var op : List.of("recurring", "checks"))
                assertThatThrownBy(() -> session(op, LIST)).as(op).isInstanceOf(SecurityException.class);
        }

        /** The answers are about the person, but they say something about the work of somebody else. */
        @Test
        @UnboundEntryPoint
        void shouldKeepTheWorkOfAContributorWithoutAiAwayFromTheSessionOfAnotherPerson() {
            prepared(() -> {
                work("no");
                work("no");
            });
            long contributor = asCaller(() -> giveTheNewestWorkToAnotherMember());
            openSession();
            var about = asCaller(() -> checkOn(scenario.item().getId()));
            var due = session("recurring", "{}").path("due");
            assertThat(due.path("work")).hasSize(2);
            assertThat(session("checks", one(about)).path("found").asBoolean()).isTrue();

            choose(contributor, "NO_AI");

            assertThat(session("recurring", "{}").has("due")).isFalse();
            var text = new Text("The reason is missing", "Two pull requests give no reason.", "Start with the reason.");
            assertThat(asCaller(() -> RecurringFeedbackPageIntegrationTest.this.due.save(
                            workspace, account, UUID.fromString(due.path("id").asString()), text, Set.of())))
                    .hasValueSatisfying(refused -> assertThat(refused).contains("no longer due"));
            var listed = session("checks", LIST);
            assertThat(listed.path("items")).hasSize(1);
            assertThat(listed.path("items").get(0).asString())
                    .isNotEqualTo(scenario.item().getId().toString());
            assertThat(listed.path("text").asString()).doesNotContain(about.toString());
            assertThat(session("checks", one(about)).path("found").asBoolean()).isFalse();

            // The person may still read what the same answer says, and so may the session when the choice changes back.
            choose(contributor, "CLOUD");
            prepared(() -> write("The reason is missing"));
            choose(contributor, "NO_AI");
            assertThat(onlyCard(token).path("evidence").findValuesAsString("checkId"))
                    .hasSize(2)
                    .contains(about.toString());
        }

        @Test
        @UnboundEntryPoint
        void shouldGiveTheSessionTheSameAnswersThatThePersonReads() {
            prepared(() -> {
                work("yes");
                work("no");
                work("no");
            });
            openSession();
            var due = session("recurring", "{}").path("due").path("work");
            prepared(() -> write("The reason is missing"));

            var evidence = onlyCard(token).path("evidence");
            assertThat(evidence).hasSize(2);
            assertThat(due.valueStream()
                            .map(work -> tuple(
                                    at(work, "at"),
                                    work.path("statements").get(0).asString())))
                    .containsExactlyElementsOf(evidence.valueStream()
                            .map(one -> tuple(
                                    at(one, "recordedAt"), one.path("summary").asString()))
                            .toList());
            var listed = session("checks", LIST).path("text").asString();
            assertThat(evidence.findValuesAsString("checkId"))
                    .allSatisfy(check ->
                            assertThat(listed).contains(check + ": \"Does the description give the reason?\" NOT_MET"));
            assertThat(listed.lines().filter(line -> line.contains(" MET ("))).hasSize(1);
        }

        @Test
        @UnboundEntryPoint
        void shouldDeleteACardInTheNightAfterItsTimeIsOver() {
            prepared(RecurringFeedbackPageIntegrationTest.this::cardAboutThreePullRequests);
            var cutoff = history.historyCutoff(Instant.now());

            prepared(() -> retention.purgeWorkspace(workspace, cutoff));
            assertThat(cards(token)).as("its time is not over").hasSize(1);

            prepared(() -> jdbc.update(
                    "UPDATE recurring_feedback SET prepared_at=? WHERE workspace_id=?",
                    Timestamp.from(cutoff.minusSeconds(1)),
                    workspace));
            ScheduledLocks.free(jdbc, CheckRetentionService.class, "purge");
            retention.purge();
            prepared(() -> assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM recurring_feedback WHERE workspace_id=?", Integer.class, workspace))
                    .isZero());
        }

        private void prepared(Runnable work) {
            asCaller(() -> {
                work.run();
                return true;
            });
        }
    }

    /** An admin turned the Workflow off after the review, so its words reach nobody who was not told yet. */
    @Test
    void shouldGiveTheSessionNoWordsOfAWorkflowThatIsOff() {
        work("no");
        var finding = inWorkspace(() -> jdbc.queryForObject(
                "SELECT finding_id FROM reviews.finding_version WHERE workspace_id=?", UUID.class, workspace));
        inWorkspace(() -> jdbc.update(
                "UPDATE review_assignment SET workflow_version='{\"workflow\":\"descriptions\"}' WHERE workspace_id=?",
                workspace));
        openSession();
        assertThat(take(finding).path("evidence"))
                .singleElement()
                .satisfies(one -> assertThat(one.path("text").asString()).contains("gives no reason"));

        inWorkspace(() -> jdbc.update("""
                UPDATE workflow_head SET off_version_id=active_version_id,active_version_id=NULL,turned_off_at=now()
                WHERE workspace_id=? AND workflow_key='descriptions'
                """, workspace));

        assertThat(take(finding).path("evidence")).isEmpty();
    }

    /** The review told the person about the work before the contributor chose, so the words are stored already. */
    @Test
    void shouldGiveTheSessionNoWordsOfAFindingOnWorkThatAnotherPersonKeepsFromAi() {
        work("no");
        var finding = inWorkspace(() -> jdbc.queryForObject(
                "SELECT finding_id FROM reviews.finding_version WHERE workspace_id=?", UUID.class, workspace));
        long contributor = giveTheNewestWorkToAnotherMember();
        openSession();
        assertThat(take(finding).path("evidence")).hasSize(1);

        choose(contributor, "NO_AI");

        assertThat(take(finding).path("evidence")).isEmpty();
    }

    /** The same token takes the same point again. */
    private JsonNode take(UUID finding) {
        var address = Sessions.personal(workspace, account);
        var request = json.createObjectNode()
                .put("item", scenario.item().getId().toString())
                .put("personal", address)
                .put("token", "turn-1");
        request.putArray("entries").add(new EntryKey(finding, People.person(account), Place.PRIVATE).text());
        return together.call(workspace, address, "take", "turn-1", request, null);
    }

    private static Instant at(JsonNode answer, String field) {
        return Instant.parse(answer.path(field).asString());
    }

    private static String one(UUID check) {
        return "{\"request\":{\"op\":\"one\",\"id\":\"" + check + "\"}}";
    }

    private void openSession() {
        choose(account, "CLOUD");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO session(address,workspace_id,account_id) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                        Sessions.personal(workspace, account),
                        workspace,
                        account);
    }

    /** What the session of the person gets, through the door that it calls. */
    private JsonNode session(String op, String body) {
        var binding = new SessionCallbacks.Binding(
                workspace, "session:" + Sessions.personal(workspace, account), account, 1, "PERSONAL");
        return asCaller(() -> sessions.stream()
                .filter(owner -> owner.kind().equals("personal"))
                .findFirst()
                .orElseThrow()
                .invoke(binding, op, json.readTree(body)));
    }

    /** As the controller of the runtime does, in the organization and the workspace of the session. */
    private <T> T asCaller(Supplier<T> call) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(call::get));
    }

    private void choose(long who, String choice) {
        jdbc.update("UPDATE account SET ai_choice=?,ai_choice_at=now() WHERE id=?", choice, who);
    }

    private UUID checkOn(long item) {
        return inWorkspace(() -> jdbc.queryForObject(
                "SELECT id FROM reviews.review_check WHERE workspace_id=? AND item_id=?", UUID.class, workspace, item));
    }

    /** Another member wrote the pull request of the newest answer. */
    private long giveTheNewestWorkToAnotherMember() {
        long other = Objects.requireNonNull(data.member(workspace).getId());
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", other);
        long author = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO provider_user(server_id,provider_user_key,provider_team_id,login)
                SELECT server_id,'424242',provider_team_id,'another-developer' FROM identity WHERE account_id=?
                RETURNING id
                """, Long.class, account));
        jdbc.update("""
                INSERT INTO identity(organization_id,account_id,server_id,provider_user_key,provider_team_id,linked_via)
                SELECT organization_id,?,server_id,'424242',provider_team_id,'MANUAL' FROM identity WHERE account_id=?
                """, other, account);
        assertThat(jdbc.update(
                        """
                        UPDATE github.pull_request SET author_id=? WHERE server_id=? AND CAST(native_id AS text)=?
                        """,
                        author,
                        scenario.item().getServerId(),
                        scenario.item().getNativeId()))
                .isOne();
        return other;
    }

    /** Each card has its own question. Many of them wait for the database no more often than one. */
    @Test
    void shouldReadFiftyCardsAndTheirCleanWorkWithTheStatementsOfOneCard(@Autowired SqlRequestTrace requests) {
        publish(
                2,
                IntStream.range(0, 50)
                        .mapToObj(number -> CRITERION.replace("gives-reason", "gives-reason-" + number))
                        .collect(Collectors.joining(",")));
        var questions = workflow.questions().all();
        for (int i = 0; i < 2; i++) work("no", questions);
        var written = new ArrayList<String>();
        written.add(card(questions.getFirst()).id().toString());
        onlyCard(token);
        var one = requests.measure(http, client -> cards(client, token));
        assertThat(one.value()).hasSize(1);

        questions.stream()
                .skip(1)
                .forEach(question -> written.add(card(question).id().toString()));
        var fifty = requests.measure(http, client -> cards(client, token));
        assertThat(fifty.value().valueStream().map(card -> card.path("id").asString()))
                .containsExactlyInAnyOrderElementsOf(written);
        assertThat(fifty.value())
                .allSatisfy(card -> assertThat(card.path("evidence"))
                        .hasSize(2)
                        .allSatisfy(work -> assertThat(work.path("summary").asString())
                                .isEqualTo("The description gives no reason.")));
        assertThat(fifty.statements()).isEqualTo(one.statements());

        for (int i = 0; i < 2; i++) work("yes", questions);
        var clean = requests.measure(http, client -> cards(client, token));
        assertThat(clean.value())
                .hasSize(50)
                .allSatisfy(card -> assertThat(card.path("cleanWork")).hasSize(2));
        assertThat(clean.statements()).isEqualTo(one.statements());
    }

    @Test
    void shouldShowThePresentNameOfThePracticeAndCloseWhenTheQuestionItselfChanges() {
        cardAboutThreePullRequests();
        published.practice(
                workspace, scenario.practice().key(), "Reasons first", "A description gives its reason first.");
        publish(2, CRITERION);
        work("yes");
        var open = onlyCard(token);
        assertThat(open.path("name").asString()).isEqualTo("Reasons first");
        assertThat(open.path("closedAt").isNull())
                .as("the reviews still ask the same")
                .isTrue();
        assertThat(open.path("cleanWork")).hasSize(1);

        publish(3, CRITERION.replace("give the reason?", "say who needs the change?"));
        work("yes");
        var closed = onlyCard(token);
        assertThat(closed.path("closedBy").asString()).isEqualTo("PRACTICE_CHANGED");
        assertThat(closed.path("cleanWork"))
                .as("an answer to another question shows nothing about this card")
                .isEmpty();
    }

    private void publish(int number, String criteria) {
        workflow = published.publish(workspace, "descriptions", number, """
                {"name":"Descriptions","reads":[{"partType":"comment","required":true}],"criteria":[%s]}
                """.formatted(criteria)
                .replace("the-practice", scenario.practice().key()));
    }

    private RecurringFeedback cardAboutThreePullRequests() {
        for (int i = 0; i < 3; i++) work("no");
        var card = card(workflow.criterion("gives-reason"));
        assertThat(card.checks()).hasSize(3);
        return card;
    }

    private RecurringFeedback card(Criteria.Criterion question) {
        var problems = answers.problems(workspace, account, question.id(), start);
        var card = new RecurringFeedback(
                UUID.randomUUID(),
                workspace,
                account,
                question.id(),
                "Say why you change something",
                "Three pull requests say what changes and not why.",
                "start the description with the reason.",
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                null,
                null,
                problems.stream().map(CriterionAnswers.Problem::check).collect(Collectors.toSet()));
        transactions.executeWithoutResult(_ -> rows.add(card, Set.of()));
        return card;
    }

    /** A review of another pull request of the person that the work itself started. */
    private void work(String option) {
        work(option, List.of(workflow.criterion("gives-reason")));
    }

    private void work(String option, List<Criteria.Criterion> questions) {
        scenario = monitored.another(scenario);
        long item = scenario.item().getId();
        boolean missing = option.equals("no");
        var digest = CanonicalDigest.sha256Hex(TEXT);
        var quote = new ReviewEvidence.Proof(
                "LOCATION",
                false,
                item,
                scenario.item().getActingConnectionId(),
                "v1",
                PLACE.partType(),
                PLACE.partKey(),
                null,
                1,
                1,
                TEXT,
                null,
                null,
                digest,
                null,
                null,
                null,
                List.of(person));
        var slugs = List.of(scenario.practice().key());
        var said = new RunAnswers(
                questions.stream()
                        .map(question ->
                                new Coverage(question.id(), question.versionId(), true, List.of(PLACE), List.of()))
                        .toList(),
                IntStream.range(0, questions.size())
                        .mapToObj(index -> new Answer(
                                UUID.randomUUID(),
                                questions.get(index).id(),
                                questions.get(index).versionId(),
                                "RUBRIC",
                                PLACE,
                                null,
                                "ANSWERED",
                                null,
                                option,
                                null,
                                null,
                                null,
                                start,
                                List.of(person),
                                List.of(new Output(
                                        "MODEL",
                                        "judge",
                                        null,
                                        "call",
                                        "ANSWERED",
                                        option,
                                        null,
                                        null,
                                        0.9,
                                        0.8,
                                        List.of(0.2, 0.8))),
                                List.of(quote),
                                missing ? List.of(index + 1) : List.of()))
                        .toList(),
                missing
                        ? IntStream.rangeClosed(1, questions.size())
                                .mapToObj(number -> new Claim(
                                        number,
                                        null,
                                        "NEGATIVE",
                                        "ACTIVE",
                                        "The description gives no reason.",
                                        "MINOR",
                                        "The reader has to guess.",
                                        slugs,
                                        slugs,
                                        List.of(quote.asSubject())))
                                .toList()
                        : List.of(),
                Map.of(new Spot(item, "comment", "1"), digest));
        inWorkspace(() -> {
            var at = Instant.now();
            var review =
                    data.activeReview(scenario, account, ReviewStatus.RUNNING, start.plus(1, ChronoUnit.HOURS), null);
            var run = data.run(workspace, review.getId(), at, at, null);
            items.lock(workspace, item);
            var by = new CriterionChecks.By(
                    workspace,
                    review.getId(),
                    run,
                    "descriptions",
                    workflow.version(),
                    item,
                    Objects.requireNonNull(review.getItemVersion()),
                    review.getOrderedAt(),
                    Set.of());
            boolean askAgain = reviewAdmission.admit(by, said, at);
            announcements.admitted(by, List.of(), at);
            return askAgain;
        });
    }

    @Override
    public long serviceWorkspaceId() {
        return workspace;
    }

    private List<String> disputes() {
        return inWorkspace(() ->
                jdbc.queryForList("SELECT reason FROM reviews.dispute WHERE workspace_id=?", String.class, workspace));
    }

    /** The resolution that the card holds itself. */
    private @Nullable String mark() {
        return inWorkspace(() -> jdbc.queryForList("""
                        SELECT COALESCE(resolution,'') FROM feedback_response
                        WHERE workspace_id=? ORDER BY created_at DESC,id DESC LIMIT 1
                        """, String.class, workspace)).stream()
                .filter(mark -> !mark.isEmpty())
                .findFirst()
                .orElse(null);
    }

    private <T> T inWorkspace(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return work.get();
        }));
    }

    private JsonNode onlyCard(String reader) {
        var cards = cards(reader);
        assertThat(cards).hasSize(1);
        return cards.get(0);
    }

    private JsonNode cards(String reader) {
        return cards(http, reader);
    }

    private JsonNode cards(WebTestClient client, String reader) {
        return Objects.requireNonNull(request(client, HttpMethod.GET, reader, "/practice-page", null)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private void send(HttpMethod method, String reader, String path, @Nullable Map<String, String> body) {
        request(method, reader, path, body).expectStatus().isOk();
    }

    private WebTestClient.ResponseSpec request(
            HttpMethod method, String reader, String path, @Nullable Map<String, String> body) {
        return request(http, method, reader, path, body);
    }

    private WebTestClient.ResponseSpec request(
            WebTestClient client, HttpMethod method, String reader, String path, @Nullable Map<String, String> body) {
        var request = client.method(method)
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/feedback" + path)
                .headers(headers -> headers.setBearerAuth(reader));
        return (body == null
                        ? request
                        : request.contentType(MediaType.APPLICATION_JSON).bodyValue(body))
                .exchange();
    }
}
