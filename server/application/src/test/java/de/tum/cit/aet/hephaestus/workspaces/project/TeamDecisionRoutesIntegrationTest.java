package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The routes through which a team project reads and records its decisions (ADR 0165 decision 8): who may read and
 * write, what a reference reads after its version ends, what an erased author shows, and how a stale write is refused.
 * Only current members read and write (ADR 0167 and ADR 0165, amendments of 2026-12-07). Team reviews are written with
 * SQL, because the review routes do not seal them in a test.
 */
class TeamDecisionRoutesIntegrationTest extends BaseIntegrationTest {
    private static final Instant SEALED = Instant.now().minus(Duration.ofHours(1));
    private static final String IDENTITY = "key:problem-1";
    private static final String NOTE = "We keep the cup list on the board.";
    private static final String CHANGED_SINCE_SHOWN =
            ProblemType.CHANGED_SINCE_SHOWN.uri().toString();
    // The first id of an answer is the decision's own: it is the record's first component.
    private static final Pattern ID = Pattern.compile("\"id\":\"([0-9a-f-]{36})\"");

    @Autowired
    private WebTestClient web;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long practice;
    private long author;
    private long classmate;
    private UUID team;
    private long board;
    private long item;
    private UUID version;
    private UUID problem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", ws());
        practice = Objects.requireNonNull(scenario.practice().getId());
        author = account(course, WorkspaceRole.MEMBER);
        classmate = account(course, WorkspaceRole.MEMBER);
        team = teams.team(course, author, classmate);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        // The classmate submits, so that an erasure of the author does not also end the version.
        version = teams.version(course, board, classmate);
        problem = problem(team, item, version, IDENTITY);
    }

    @Test
    void shouldRecordAFirstDecisionAndReadItBackAsAMember() {
        var body = record(author, problem, "OPEN", NOTE, null)
                .expectStatus()
                .isCreated()
                .expectBody();
        UUID id = idOf(body);

        body.jsonPath("$.chainId").isEqualTo(id.toString());
        body.jsonPath("$.state").isEqualTo("OPEN");
        body.jsonPath("$.note").isEqualTo(NOTE);
        body.jsonPath("$.author.you").isEqualTo(true);
        body.jsonPath("$.author.former").isEqualTo(false);
        body.jsonPath("$.problem.problemId").isEqualTo(problem.toString());
        body.jsonPath("$.problem.versionId").isEqualTo(version.toString());
        var row = row(id);
        assertThat(row)
                .containsEntry("root_id", id)
                .containsEntry("supersedes_id", null)
                .containsEntry("version_id", version)
                .containsEntry("practice_id", practice)
                .containsEntry("problem_identity", IDENTITY)
                .containsEntry("state", "OPEN")
                .containsEntry("note", NOTE)
                .containsEntry("decided_by", author);

        var list = list(classmate, null).expectStatus().isOk().expectBody();
        list.jsonPath("$.length()").isEqualTo(1);
        list.jsonPath("$[0].id").isEqualTo(id.toString());
        list.jsonPath("$[0].note").isEqualTo(NOTE);
        list.jsonPath("$[0].author.displayName").isEqualTo("Student");
        list.jsonPath("$[0].author.you").isEqualTo(false);
        list.jsonPath("$[0].problem.summary").isNotEmpty();
    }

    @Test
    void shouldStoreNoNoteWhenTheMemberWritesNone() {
        UUID id = recorded(author, problem, "DISMISSED", null, null);

        assertThat(row(id)).containsEntry("note", null).containsEntry("state", "DISMISSED");
    }

    @Test
    void shouldSupersedeTheCurrentDecisionAndListOnlyTheNewOne() {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        UUID second = recorded(classmate, problem, "ACTED_ON", "We moved it to Friday.", first);

        assertThat(row(second))
                .containsEntry("root_id", first)
                .containsEntry("supersedes_id", first)
                .containsEntry("state", "ACTED_ON")
                .containsEntry("decided_by", classmate);
        var list = list(author, null).expectStatus().isOk().expectBody();
        list.jsonPath("$.length()").isEqualTo(1);
        list.jsonPath("$[0].id").isEqualTo(second.toString());
        list.jsonPath("$[0].chainId").isEqualTo(first.toString());
        list.jsonPath("$[0].note").isEqualTo("We moved it to Friday.");
    }

    @Test
    void shouldRefuseAStaleSupersedeAsChangedSinceShown() {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        recorded(classmate, problem, "ACTED_ON", null, first);

        record(author, problem, "DISMISSED", "Shown before the change", first)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(CHANGED_SINCE_SHOWN);
        assertThat(notesOfTeam()).doesNotContain("Shown before the change");
    }

    @Test
    void shouldRefuseASecondFirstDecisionAboutTheSameProblem() {
        recorded(author, problem, "OPEN", NOTE, null);

        record(classmate, problem, "DISMISSED", "A parallel first", null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(CHANGED_SINCE_SHOWN);
        assertThat(notesOfTeam()).doesNotContain("A parallel first");
    }

    @Test
    void shouldRefuseToSupersedeTheDecisionOfAnotherProblemAsForAnUnknownChain() {
        UUID other = problem(team, item, version, "key:problem-2");
        UUID aboutOther = recorded(author, other, "OPEN", NOTE, null);
        String unknown = notFound(record(author, problem, "OPEN", "Not about that one", UUID.randomUUID()));

        // This problem has no decision yet.
        assertThat(notFound(record(author, problem, "OPEN", "Not about that one", aboutOther)))
                .isEqualTo(unknown);
        // Reading again never turns the other problem's decision into this problem's.
        recorded(author, problem, "OPEN", NOTE, null);
        assertThat(notFound(record(author, problem, "DISMISSED", "Not about that one", aboutOther)))
                .isEqualTo(unknown);
        assertThat(notesOfTeam()).containsExactlyInAnyOrder(NOTE, NOTE).doesNotContain("Not about that one");
    }

    @Test
    void shouldAnswerAnUnknownChainAsNotFound() {
        record(author, problem, "OPEN", "No such chain", UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(notesOfTeam()).doesNotContain("No such chain");
    }

    @Test
    void shouldListOnlyTheDecisionAboutTheNamedProblem() {
        UUID other = problem(team, item, version, "key:problem-2");
        recorded(author, other, "OPEN", "About the other one", null);
        UUID about = recorded(author, problem, "OPEN", NOTE, null);

        var body = list(author, problem).expectStatus().isOk().expectBody();
        body.jsonPath("$.length()").isEqualTo(1);
        body.jsonPath("$[0].id").isEqualTo(about.toString());
        list(author, UUID.randomUUID()).expectStatus().isNotFound().expectBody(Void.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = WorkspaceRole.class,
            names = {"MEMBER", "ADMIN", "OWNER"})
    void shouldAnswerEveryoneOutsideTheTeamAsForAnUnknownTeam(WorkspaceRole role) {
        recorded(author, problem, "OPEN", NOTE, null);
        long outsider = account(course, role);
        String unknown = notFound(list(author, UUID.randomUUID(), null));

        assertThat(notFound(list(outsider, team, null))).isEqualTo(unknown);
        assertThat(notFound(record(outsider, team, problem, "OPEN", "From outside", null)))
                .isEqualTo(notFound(record(author, UUID.randomUUID(), problem, "OPEN", "From outside", null)));
        assertThat(notesOfTeam()).doesNotContain("From outside");
    }

    @ParameterizedTest
    @EnumSource(
            value = WorkspaceRole.class,
            names = {"ADMIN", "OWNER"})
    void shouldReadAndWriteForAnAdminOrOwnerWhoIsAMember(WorkspaceRole role) {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        long staff = account(course, role);
        teams.join(course, team, staff, Instant.now());

        list(staff, null).expectStatus().isOk().expectBody().jsonPath("$[0].id").isEqualTo(first.toString());
        UUID second = recorded(staff, problem, "DISMISSED", null, first);
        assertThat(row(second)).containsEntry("decided_by", staff);
    }

    @Test
    void shouldReadEveryDecisionForAMemberWhoJoinedLaterAnd404AfterTheyLeave() {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        long late = account(course, WorkspaceRole.MEMBER);
        teams.join(course, team, late, Instant.now());

        list(late, null).expectStatus().isOk().expectBody().jsonPath("$[0].id").isEqualTo(first.toString());

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, late);
        list(late, null).expectStatus().isNotFound().expectBody(Void.class);
        record(late, problem, "ACTED_ON", "After leaving", first)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(notesOfTeam()).doesNotContain("After leaving");
    }

    @Test
    void shouldAnswerAMemberOfAnotherTeamAndAProblemOfAnotherTeamAsNotFound() {
        long other = account(course, WorkspaceRole.MEMBER);
        UUID otherTeam = teams.team(course, other, author);
        long otherBoard = teams.teamItem(course, otherTeam, "team.board");
        long otherItem = teams.item(course, "team.board", otherBoard);
        UUID otherProblem = problem(otherTeam, otherItem, teams.version(course, otherBoard, other), IDENTITY);

        list(other, null).expectStatus().isNotFound().expectBody(Void.class);
        // The author is in both teams: a problem of one team never becomes a decision of the other.
        record(author, otherProblem, "OPEN", "Wrong team", null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(notesOfTeam()).doesNotContain("Wrong team");
    }

    @Test
    void shouldAnswerATeamOfAnotherWorkspaceAsForAnUnknownTeam() {
        Workspace elsewhere = data.scenario().workspace();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", elsewhere.getId());
        memberships.createMembership(elsewhere, author, WorkspaceRole.MEMBER);
        UUID theirs = teams.team(elsewhere, author);

        assertThat(notFound(list(author, theirs, null))).isEqualTo(notFound(list(author, UUID.randomUUID(), null)));
        record(author, theirs, problem, "OPEN", "Elsewhere", null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldAnswerNotFoundWhileTeamMentoringIsOffAndShowTheSameDecisionOnceItIsBackOn() {
        UUID id = recorded(author, problem, "OPEN", NOTE, null);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", ws());

        assertThat(notFound(list(author, null))).isEqualTo(notFound(list(author, UUID.randomUUID(), null)));
        assertThat(notFound(record(author, problem, "OPEN", "While off", id)))
                .isEqualTo(notFound(record(author, UUID.randomUUID(), problem, "OPEN", "While off", id)));
        assertThat(notesOfTeam()).doesNotContain("While off");

        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", ws());

        var body = list(author, null).expectStatus().isOk().expectBody();
        body.jsonPath("$.length()").isEqualTo(1);
        body.jsonPath("$[0].id").isEqualTo(id.toString());
        body.jsonPath("$[0].note").isEqualTo(NOTE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITHDRAWN", "ERASED"})
    void shouldKeepTheDecisionAndShowItsProblemAsUnavailableAfterTheVersionEnds(String state) {
        UUID id = recorded(author, problem, "ACTED_ON", NOTE, null);
        end(version, state);

        var body = list(author, null).expectStatus().isOk().expectBody();
        body.jsonPath("$[0].id").isEqualTo(id.toString());
        body.jsonPath("$[0].note").isEqualTo(NOTE);
        body.jsonPath("$[0].problem").doesNotExist();
        record(author, problem, "DISMISSED", "On an ended version", id)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(notesOfTeam()).doesNotContain("On an ended version");
    }

    @Test
    void shouldShowTheProblemAsUnavailableAfterTheVersionExpires() {
        recorded(author, problem, "OPEN", NOTE, null);
        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second'"
                        + " WHERE id = ? AND workspace_id = ?",
                version,
                ws());

        list(author, null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].problem")
                .doesNotExist();
    }

    @Test
    void shouldRefuseASupersedeWhenAWithdrawalCommitsAfterTheCitationWasRead() throws Exception {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        // The withdrawal holds the version, as the withdrawal route does, until the request waits for it.
        var withdrawal = HeldTransaction.holdIn(transactions, jdbc, () -> end(version, "WITHDRAWN"));
        var superseding = CompletableFuture.supplyAsync(
                () -> statusOf(record(author, problem, "ACTED_ON", "After the withdrawal", first)));

        withdrawal.commitAfter(superseding);

        assertThat(superseding.get(20, TimeUnit.SECONDS)).isEqualTo(404);
        assertStillCurrent(first);
    }

    @Test
    void shouldRefuseASupersedeWhenAnExpiryDateMovedBackCommitsAfterTheCitationWasRead() throws Exception {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        var expiry = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE team_item_version SET expires_at = now() - interval '1 second'"
                                + " WHERE id = ? AND workspace_id = ?",
                        version,
                        ws()));
        var superseding = CompletableFuture.supplyAsync(
                () -> statusOf(record(author, problem, "ACTED_ON", "After the expiry", first)));

        expiry.commitAfter(superseding);

        assertThat(superseding.get(20, TimeUnit.SECONDS)).isEqualTo(404);
        assertStillCurrent(first);
    }

    @Test
    void shouldRefuseASupersedeWhoseVersionExpiresWhileTheRequestWaitsForTheVersion() throws Exception {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        // The version is available when the citation is read. Nothing writes it when its expiry date passes.
        jdbc.update(
                "UPDATE team_item_version SET expires_at = clock_timestamp() + interval '3 seconds'"
                        + " WHERE id = ? AND workspace_id = ?",
                version,
                ws());
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList(
                        "SELECT id FROM team_item_version WHERE id = ? AND workspace_id = ? FOR NO KEY UPDATE",
                        UUID.class,
                        version,
                        ws()));
        var superseding = CompletableFuture.supplyAsync(
                () -> statusOf(record(author, problem, "ACTED_ON", "After the expiry date", first)));

        holder.commitAfter(
                superseding,
                () -> Awaitility.await()
                        .atMost(20, TimeUnit.SECONDS)
                        .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT expires_at <= clock_timestamp() FROM team_item_version"
                                        + " WHERE id = ? AND workspace_id = ?",
                                Boolean.class,
                                version,
                                ws()))));

        assertThat(superseding.get(20, TimeUnit.SECONDS)).isEqualTo(404);
        assertStillCurrent(first);
    }

    @Test
    void shouldSupersedeADecisionOnAnEndedVersionWithTheSameProblemOfALaterVersion() {
        UUID first = recorded(author, problem, "OPEN", NOTE, null);
        end(version, "WITHDRAWN");
        UUID later = teams.version(course, board, classmate);
        UUID again = problem(team, item, later, IDENTITY);

        var found = list(author, again).expectStatus().isOk().expectBody();
        found.jsonPath("$[0].id").isEqualTo(first.toString());
        found.jsonPath("$[0].problem").doesNotExist();
        UUID second = recorded(author, again, "ACTED_ON", "Fixed in the new version.", first);

        assertThat(row(second))
                .containsEntry("root_id", first)
                .containsEntry("supersedes_id", first)
                .containsEntry("version_id", later);
        list(author, null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].problem.problemId")
                .isEqualTo(again.toString());
    }

    @Test
    void shouldShowNoAuthorOnceAnErasureRemovedThem() {
        UUID id = recorded(author, problem, "OPEN", NOTE, null);
        // An erasure removes only the author: the guard lets no other column change.
        jdbc.update("UPDATE team_decision SET decided_by = NULL WHERE id = ?", id);

        var body = list(classmate, null).expectStatus().isOk().expectBody();
        body.jsonPath("$[0].id").isEqualTo(id.toString());
        body.jsonPath("$[0].author").doesNotExist();
        body.jsonPath("$[0].note").isEqualTo(NOTE);
        assertThat(row(id)).containsEntry("decided_by", null);
    }

    @Test
    void shouldMarkAnAuthorWhoLeftTheTeamAsFormer() {
        recorded(author, problem, "OPEN", NOTE, null);
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author);

        var body = list(classmate, null).expectStatus().isOk().expectBody();
        body.jsonPath("$[0].author.displayName").isEqualTo("Student");
        body.jsonPath("$[0].author.former").isEqualTo(true);
    }

    @Test
    void shouldRefuseABodyThatIsNotValid() {
        var unknownState = new LinkedHashMap<String, Object>(Map.of("problemId", problem, "state", "MAYBE"));
        var noProblem = new LinkedHashMap<String, Object>(Map.of("state", "OPEN"));
        var longNote = new LinkedHashMap<String, Object>(
                Map.of("problemId", problem, "state", "OPEN", "note", "x".repeat(2001)));
        var blankNote = new LinkedHashMap<String, Object>(Map.of("problemId", problem, "state", "OPEN", "note", "  "));

        for (var body : List.of(unknownState, noProblem, longNote, blankNote))
            post(author, team, body).expectStatus().isBadRequest().expectBody(Void.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_decision WHERE team_id = ?", Long.class, team))
                .isZero();
        // The cap counts characters: a note of exactly 2000 is the member's to write.
        recorded(author, problem, "OPEN", "x".repeat(2000), null);
    }

    @Test
    void shouldRefuseAStateThatIsANumber() {
        refusesWithNoRecord(body(1, null)).expectBody(Void.class);
    }

    @Test
    void shouldRefuseAStateThatIsANumberInAString() {
        refusesWithNoRecord(body("1", null)).expectBody(Void.class);
    }

    @Test
    void shouldRefuseANoteWithANullCharacter() {
        refusesWithNoRecord(body("OPEN", "a\0b"))
                .expectBody()
                .jsonPath("$.errors.note")
                .isNotEmpty();
    }

    @Test
    void shouldRefuseANoteOfUnicodeSpacesOnly() {
        refusesWithNoRecord(body("OPEN", "\u2003\u2003"))
                .expectBody()
                .jsonPath("$.errors.note")
                .isNotEmpty();
    }

    // The JSON escapes reach the server as sent: a client library might refuse to write a lone surrogate.
    @ParameterizedTest
    @ValueSource(
            strings = {
                "\\u200B",
                "\\u200D\\u200D",
                "\\uFEFF",
                "\\u001C",
                "\\uD800",
                "a\\uD800b",
                "\\u2800",
                "\\u115F",
                "\\u1160",
                "\\u3164",
                "\\uFFA0",
                "\\uFE0F",
                "\\uFE0E\\uFE0F",
                "\\uDB40\\uDD00",
                "\\u180B",
                "\\u180C",
                "\\u180D",
                "\\u180F",
                "\\u034F"
            })
    void shouldRefuseANoteThatShowsNothingOrThatStorageWouldChange(String escapedNote) {
        refusesWithNoRecord("{\"problemId\":\"" + problem + "\",\"state\":\"OPEN\",\"note\":\"" + escapedNote + "\"}")
                .expectBody()
                .jsonPath("$.errors.note")
                .isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "123", "{}", "[\"a\"]"})
    void shouldRefuseANoteThatIsNotAJsonString(String note) {
        refusesWithNoRecord("{\"problemId\":\"" + problem + "\",\"state\":\"OPEN\",\"note\":" + note + "}")
                .expectBody(Void.class);
    }

    // A heart with its emoji variation selector, a thumbs-up with a joiner, and a person and a laptop joined as one.
    @ParameterizedTest
    @ValueSource(strings = {"\u2764\uFE0F", "\uD83D\uDC4D\u200D ok", "\uD83D\uDC69\u200D\uD83D\uDCBB"})
    void shouldStoreANoteWithAVisibleCharacterBesideAnIgnorableOneAsSent(String note) {
        post(author, team, body("OPEN", note)).expectStatus().isCreated();
        assertThat(notesOfTeam()).containsExactly(note);
    }

    // --- Fixtures -----------------------------------------------------------------------------------------------

    // A problem with the given identity of a team review of the observed version, linked to the team and sealed with
    // observations only: what a decision cites.
    private UUID problem(UUID teamId, long itemId, UUID observed, String identity) {
        UUID result = teams.resultWithProblem(
                scenario, "TEAM", teamId, "SUBMITTED_VERSION", itemId, observed.toString(), null, SEALED);
        teams.link(course, result, teamId);
        UUID review = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_id FROM result WHERE id = ? AND workspace_id = ?", UUID.class, result, ws()));
        jdbc.update(
                "UPDATE review SET feedback_producer = 'OBSERVATIONS', sealed_at = ?, completed_at = ?"
                        + " WHERE id = ? AND workspace_id = ?",
                Timestamp.from(SEALED),
                Timestamp.from(SEALED),
                review,
                ws());
        jdbc.update("UPDATE problem SET identity = ? WHERE result_id = ? AND workspace_id = ?", identity, result, ws());
        return teams.problemOf(result);
    }

    private void end(UUID versionId, String state) {
        jdbc.update(
                "UPDATE team_item_version SET state = ?, title = NULL,"
                        + " submitted_by = CASE WHEN ? = 'ERASED' THEN NULL ELSE submitted_by END"
                        + " WHERE id = ? AND workspace_id = ?",
                state,
                state,
                versionId,
                ws());
    }

    private Map<String, Object> body(Object state, @Nullable String note) {
        var body = new LinkedHashMap<String, Object>();
        body.put("problemId", problem);
        body.put("state", state);
        if (note != null) body.put("note", note);
        return body;
    }

    private WebTestClient.ResponseSpec refusesWithNoRecord(Object body) {
        var response = post(author, team, body);
        response.expectStatus().isBadRequest();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_decision WHERE team_id = ?", Long.class, team))
                .isZero();
        return response;
    }

    // The current decision of the team is still the first one, and it no longer reads through its problem.
    private void assertStillCurrent(UUID first) {
        assertThat(notesOfTeam()).containsExactly(NOTE);
        var body = list(author, null).expectStatus().isOk().expectBody();
        body.jsonPath("$.length()").isEqualTo(1);
        body.jsonPath("$[0].id").isEqualTo(first.toString());
        body.jsonPath("$[0].problem").doesNotExist();
    }

    private long account(Workspace workspace, WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, role);
        return id;
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap(
                "SELECT root_id, supersedes_id, version_id, practice_id, problem_identity, state, note, decided_by"
                        + " FROM team_decision WHERE id = ?",
                id);
    }

    private List<@Nullable String> notesOfTeam() {
        return jdbc.queryForList(
                "SELECT coalesce(note, '') FROM team_decision WHERE team_id = ? AND workspace_id = ?",
                String.class,
                team,
                ws());
    }

    // --- Requests -----------------------------------------------------------------------------------------------

    private UUID recorded(long writer, UUID problemId, String state, @Nullable String note, @Nullable UUID supersedes) {
        return idOf(record(writer, problemId, state, note, supersedes)
                .expectStatus()
                .isCreated()
                .expectBody());
    }

    private static int statusOf(WebTestClient.ResponseSpec response) {
        return response.expectBody().returnResult().getStatus().value();
    }

    private static UUID idOf(WebTestClient.BodyContentSpec body) {
        var id = ID.matcher(
                new String(Objects.requireNonNull(body.returnResult().getResponseBody()), StandardCharsets.UTF_8));
        assertThat(id.find()).as("the answer names its decision").isTrue();
        return UUID.fromString(Objects.requireNonNull(id.group(1)));
    }

    private WebTestClient.ResponseSpec record(
            long writer, UUID problemId, String state, @Nullable String note, @Nullable UUID supersedes) {
        return record(writer, team, problemId, state, note, supersedes);
    }

    private WebTestClient.ResponseSpec record(
            long writer, UUID teamId, UUID problemId, String state, @Nullable String note, @Nullable UUID supersedes) {
        var body = new LinkedHashMap<String, Object>();
        body.put("problemId", problemId);
        body.put("state", state);
        if (note != null) body.put("note", note);
        if (supersedes != null) body.put("supersedes", supersedes);
        return post(writer, teamId, body);
    }

    private WebTestClient.ResponseSpec post(long writer, UUID teamId, Object body) {
        return web.post()
                .uri("/workspaces/{slug}/team-projects/{team}/decisions", course.getWorkspaceSlug(), teamId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + writer))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec list(long reader, @Nullable UUID problemId) {
        return list(reader, team, problemId);
    }

    private WebTestClient.ResponseSpec list(long reader, UUID teamId, @Nullable UUID problemId) {
        return web.get()
                .uri(builder -> {
                    builder.path("/workspaces/{slug}/team-projects/{team}/decisions");
                    if (problemId != null) builder.queryParam("problemId", problemId);
                    return builder.build(course.getWorkspaceSlug(), teamId);
                })
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + reader))
                .exchange();
    }

    /* The 404 body with every id replaced, so that two answers differ only in what they say. */
    private static String notFound(WebTestClient.ResponseSpec response) {
        byte[] body = Objects.requireNonNull(
                response.expectStatus().isNotFound().expectBody().returnResult().getResponseBody());
        return new String(body, StandardCharsets.UTF_8)
                .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "<id>")
                .replaceAll("\"requestId\":\"[0-9a-f]+\"", "\"requestId\":\"<request>\"")
                .replaceAll("\"instance\":\"[^\"]*\"", "\"instance\":\"<path>\"");
    }

    private long ws() {
        return Objects.requireNonNull(course.getId());
    }
}
