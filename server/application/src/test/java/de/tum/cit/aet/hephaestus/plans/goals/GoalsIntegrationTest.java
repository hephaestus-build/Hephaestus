package de.tum.cit.aet.hephaestus.plans.goals;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.plans.goals.GoalDTO.GoalWorkspaceDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionOperations;

/** The goals of a person, in the workspace where each was written and on the page of their account. */
@OwnerScope.StoredOwnerOperation
class GoalsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TESTING = "testing";

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    WebTestClient client;

    @Autowired
    WorkspaceLifecycleService lifecycle;

    @Autowired
    Goals service;

    @Autowired
    LearningEntryRepository entries;

    @Autowired
    MeetingTransactions meetings;

    @Autowired
    OwnerScope owners;

    @Autowired
    TransactionOperations transactions;

    @Test
    @WithMentorUser
    void shouldShowAGoalOnlyInTheWorkspaceWhereItWasWritten() {
        var one = joined("goals-one");
        var two = joined("goals-two");
        competency(one, TESTING, "Testing in one");
        competency(two, TESTING, "Testing in two");
        competency(two, "reviews", "Reviews");
        add(one, new AddGoalRequestDTO(null, TESTING, null));
        add(two, new AddGoalRequestDTO(null, TESTING, null));
        var inOne = add(one, new AddGoalRequestDTO("Ask sooner", null, null));

        assertThat(inOne)
                .extracting(GoalDTO::words, GoalsIntegrationTest::nameOf)
                .containsExactly(tuple(null, "Testing in one"), tuple("Ask sooner", null));
        assertThat(goals(two)).extracting(GoalsIntegrationTest::nameOf).containsExactly("Testing in two");

        // Neither the outcome nor the goal of the other workspace can be used from here.
        send(HttpMethod.POST, one, "", new AddGoalRequestDTO(null, "reviews", null), HttpStatus.NOT_FOUND);
        var ofTwo = goals(two).getFirst();
        send(HttpMethod.PUT, one, "/" + ofTwo.id(), state(ofTwo, Goal.State.ENDED), HttpStatus.CONFLICT);
        assertThat(goals(two).getFirst()).isEqualTo(ofTwo);
    }

    @Test
    @WithMentorUser
    void shouldRefuseAChangeOfAnOlderRevision() {
        var workspace = joined("goals-stale");
        var read =
                add(workspace, new AddGoalRequestDTO("Ask sooner", null, null)).getFirst();
        save(workspace, read, new SaveGoalRequestDTO(read.revision(), read.state(), "Ask first", null, null));
        var saved = goals(workspace).getFirst();
        var stale = new SaveGoalRequestDTO(read.revision(), read.state(), "Ask later", null, null);

        send(HttpMethod.PUT, workspace, "/" + read.id(), stale, HttpStatus.CONFLICT);
        ofTheAccount(HttpMethod.PUT, "/" + read.id(), stale, HttpStatus.CONFLICT);
        ofTheAccount(
                HttpMethod.DELETE, "/" + read.id() + "?revision=" + read.revision(), Map.of(), HttpStatus.CONFLICT);

        assertThat(goals(workspace)).containsExactly(saved);
    }

    @Test
    @WithMentorUser
    void shouldGiveTheMentorAGoalOnlyWhereItCounts() {
        var one = joined("goals-mentor-one");
        var two = joined("goals-mentor-two");
        competency(one, TESTING, "Testing");
        add(one, new AddGoalRequestDTO("Smaller tests", TESTING, null));
        add(two, new AddGoalRequestDTO("Ask sooner", null, null));
        ofTheAccount(HttpMethod.POST, "", new AddGoalRequestDTO("Write clearly", null, null), HttpStatus.OK);
        var tied = ofTheAccount().getFirst();
        long account = accountOfTheGoals();

        // A goal from the page of the account has no workspace, so nothing uses it yet.
        assertThat(ofTheAccount())
                .extracting(GoalDTO::words, GoalDTO::everywhere)
                .containsExactly(
                        tuple("Smaller tests", false), tuple("Ask sooner", false), tuple("Write clearly", false));
        assertThat(wordsForMentor(one, account)).containsExactly("Smaller tests");
        assertThat(wordsForMentor(two, account)).containsExactly("Ask sooner");

        service.saveFromSession(id(two), account, tied.id(), "call", "Other words", "ended");
        assertThat(goals(one)).containsExactly(tied);
        service.saveFromSession(id(one), account, tied.id(), "call", "Other words", "reached");
        assertThat(wordsForMentor(one, account)).containsExactly("Other words");

        // The Mentor writes a goal in the workspace of its session, and says nothing about the others.
        service.saveFromSession(id(two), account, null, "another call", "Read more code", "active");
        assertThat(wordsForMentor(one, account)).containsExactly("Other words");
        assertThat(wordsForMentor(two, account)).containsExactly("Ask sooner", "Read more code");
    }

    /** Only the person says it, and they can take it back. */
    @Test
    @WithMentorUser
    void shouldCountAGoalEverywhereUntilThePersonTakesThatBack() {
        var one = joined("goals-everywhere-one");
        var two = joined("goals-everywhere-two");
        competency(one, TESTING, "Testing");
        add(one, new AddGoalRequestDTO("Ask sooner", null, null));
        ofTheAccount(HttpMethod.POST, "", new AddGoalRequestDTO("Write clearly", null, null), HttpStatus.OK);
        long account = accountOfTheGoals();

        ofTheAccount().forEach(goal -> sayWhere(goal, true, HttpStatus.OK));
        assertThat(goals(two)).isEqualTo(ofTheAccount()).hasSize(2);
        assertThat(wordsForMentor(two, account)).containsExactly("Ask sooner", "Write clearly");
        // The same words again are the same goal, wherever the person writes them.
        assertThat(add(two, new AddGoalRequestDTO("Ask sooner", null, null))).hasSize(2);

        ofTheAccount().forEach(goal -> sayWhere(goal, false, HttpStatus.OK));
        assertThat(goals(one)).extracting(GoalDTO::words).containsExactly("Ask sooner");
        assertThat(goals(two)).isEmpty();
        assertThat(wordsForMentor(two, account)).isEmpty();

        // An outcome belongs to one workspace, so a goal that names it comes back there.
        var goal = goals(one).getFirst();
        sayWhere(goal, true, HttpStatus.OK);
        goal = goals(one).getFirst();
        save(one, goal, new SaveGoalRequestDTO(goal.revision(), Goal.State.ACTIVE, null, TESTING, null));
        assertThat(goals(one)).singleElement().satisfies(tied -> {
            assertThat(nameOf(tied)).isEqualTo("Testing");
            assertThat(tied.everywhere()).isFalse();
        });
        assertThat(goals(two)).isEmpty();
        sayWhere(goals(one).getFirst(), true, HttpStatus.CONFLICT);
        send(HttpMethod.POST, one, "", new AddGoalRequestDTO("Tests", TESTING, true), HttpStatus.CONFLICT);
    }

    private void sayWhere(GoalDTO goal, boolean everywhere, HttpStatus expected) {
        ofTheAccount(
                HttpMethod.PUT,
                "/" + goal.id(),
                new SaveGoalRequestDTO(goal.revision(), goal.state(), null, null, everywhere),
                expected);
    }

    private long accountOfTheGoals() {
        return Objects.requireNonNull(owner.queryForObject("SELECT DISTINCT account_id FROM plan_goal", Long.class));
    }

    private List<String> wordsForMentor(Workspace workspace, long account) {
        return service.forSession(id(workspace), account).stream()
                .map(GoalDTO::words)
                .toList();
    }

    @Test
    @WithMentorUser
    void shouldKeepOneActiveGoalForAnOutcome() {
        var workspace = joined("goals-single");
        competency(workspace, TESTING, "Testing");
        add(workspace, new AddGoalRequestDTO(null, TESTING, null));
        // The answer got lost, and the browser sends the same again.
        var goal = assertThat(add(workspace, new AddGoalRequestDTO(null, TESTING, null)))
                .singleElement()
                .actual();

        send(HttpMethod.POST, workspace, "", new AddGoalRequestDTO("Small tests", TESTING, null), HttpStatus.CONFLICT);

        save(workspace, goal, state(goal, Goal.State.REACHED));
        add(workspace, new AddGoalRequestDTO("Small tests", TESTING, null));
        var reached = goals(workspace).getFirst();
        assertThat(reached.state()).isEqualTo(Goal.State.REACHED);
        assertThat(nameOf(reached)).isEqualTo("Testing");
        send(HttpMethod.PUT, workspace, "/" + reached.id(), state(reached, Goal.State.ACTIVE), HttpStatus.CONFLICT);
    }

    @Test
    @WithMentorUser
    void shouldRefuseWhoIsNoMemberAndAnEmptyGoal() {
        var member = joined("goals-member");
        var foreign = workspace("goals-foreign");

        send(HttpMethod.GET, foreign, "", null, HttpStatus.NOT_FOUND);
        send(HttpMethod.POST, foreign, "", new AddGoalRequestDTO("Mine", null, null), HttpStatus.NOT_FOUND);
        send(HttpMethod.POST, member, "", new AddGoalRequestDTO(" ", null, null), HttpStatus.BAD_REQUEST);
        assertThat(goals(member)).isEmpty();
    }

    /** Both reach the goal and the ready export of its person. */
    @Test
    @WithMentorUser
    void shouldNotStopTheDeletionOfAWorkspaceWhenAGoalForItsOutcomeChangesAtTheSameTime() {
        var workspace = joined("goals-met");
        competency(workspace, TESTING, "Testing");
        add(workspace, new AddGoalRequestDTO("Smaller tests", TESTING, null));
        var goal = goals(workspace).getFirst().id();
        long account = accountOfTheGoals();
        Supplier<Boolean> change = () -> {
            try {
                service.saveFromSession(id(workspace), account, goal, "call", "Smaller tests", "reached");
                return true;
            } catch (DataIntegrityViolationException deleted) {
                return false;
            }
        };
        Supplier<Boolean> deletion = () -> {
            transactions.executeWithoutResult(status -> {
                owners.ofWorkspaceJob(id(workspace));
                entries.deleteAll(id(workspace));
            });
            return true;
        };

        meetings.meetInBothOrders(
                () -> {
                    owner.update("DELETE FROM learning_entry");
                    long competency = competency(workspace, TESTING, "Testing");
                    owner.update("""
                            UPDATE plan_goal SET workspace_id = ?, outcome_id = ?,
                                outcome_chosen_as = 'Testing', state = 'ACTIVE'
                            """, id(workspace), competency);
                    // A ready export is inserted only under the fence of its owner.
                    owner.update("""
                            WITH fence AS MATERIALIZED (SELECT a.id, pg_advisory_xact_lock(
                                hashtext('account-export-sources'), hashtext(CAST(a.id AS text)) & 63)
                                FROM account a WHERE a.id = ?)
                            INSERT INTO account_export (account_id, status, expires_at, payload)
                            SELECT id, 'READY', now() + interval '1 day', '\\x01' FROM fence
                            """, account);
                },
                Tx.stopping(change, "update plan_goal"),
                Tx.stopping(deletion, "DELETE FROM public.learning_entry"));

        assertThat(goals(workspace)).singleElement().satisfies(left -> {
            assertThat(left.words()).isEqualTo("Smaller tests");
            assertThat(left.outcome()).isNull();
        });
        assertThat(owner.queryForList("SELECT DISTINCT status FROM account_export", String.class))
                .containsExactly("EXPIRED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @WithMentorUser
    void shouldKeepEachGoalWhenTheOutcomeOrItsWorkspaceIsDeleted(boolean wholeWorkspace) {
        var home = joined("goals-home");
        var workspace = joined("goals-deleted");
        long testing = competency(workspace, TESTING, "Testing");
        long reviews = entry(workspace, "LEARNING_OUTCOME", "reviews", "Reviews");
        add(workspace, new AddGoalRequestDTO("Small tests", TESTING, null));
        add(workspace, new AddGoalRequestDTO(null, "reviews", null));
        owner.update("""
                WITH next AS (
                    INSERT INTO learning_entry_version
                        (workspace_id, learning_entry_id, type, number, name, summary, published_at)
                    VALUES (?, ?, 'LEARNING_OUTCOME', 2, 'Software reviews', 'What people learn.', now())
                    RETURNING id, learning_entry_id)
                UPDATE learning_entry e SET current_version_id = next.id FROM next WHERE e.id = next.learning_entry_id
                """, id(workspace), reviews);
        var chosen = goals(workspace).getLast();
        assertThat(nameOf(chosen)).isEqualTo("Software reviews");
        assertThat(Objects.requireNonNull(chosen.outcome()).type()).isEqualTo(LearningType.LEARNING_OUTCOME);
        // The same outcome again is no new choice.
        save(workspace, chosen, new SaveGoalRequestDTO(chosen.revision(), Goal.State.REACHED, null, "reviews", null));
        long shown = goals(workspace).getLast().revision();

        if (wholeWorkspace)
            transactions.executeWithoutResult(status -> {
                owners.ofWorkspaceJob(id(workspace));
                purgeIdle(lifecycle, workspace.getWorkspaceSlug());
            });
        else owner.update("DELETE FROM learning_entry WHERE id IN (?, ?)", testing, reviews);

        assertThat(ofTheAccount())
                .extracting(GoalDTO::words, GoalDTO::state, GoalDTO::outcomeChosenAs, GoalDTO::outcome)
                .containsExactly(
                        tuple("Small tests", Goal.State.ACTIVE, null, null),
                        tuple("Reviews", Goal.State.REACHED, null, null));
        // No other workspace gets them, neither its page nor its Mentor.
        long account = accountOfTheGoals();
        assertThat(goals(home)).isEmpty();
        assertThat(wordsForMentor(home, account)).isEmpty();
        if (!wholeWorkspace) {
            assertThat(goals(workspace)).isEqualTo(ofTheAccount());
            assertThat(wordsForMentor(workspace, account)).containsExactly("Small tests", "Reviews");
        }

        // From now on the person changes it like each goal in their own words. An old page must load it again first.
        var kept = ofTheAccount().getLast();
        ofTheAccount(
                HttpMethod.PUT,
                "/" + kept.id(),
                new SaveGoalRequestDTO(shown, Goal.State.ACTIVE, "Kinder reviews", null, null),
                HttpStatus.CONFLICT);
        ofTheAccount(
                HttpMethod.PUT,
                "/" + kept.id(),
                new SaveGoalRequestDTO(kept.revision(), Goal.State.ACTIVE, "Kinder reviews", null, null),
                HttpStatus.OK);
        assertThat(ofTheAccount().getLast().words()).isEqualTo("Kinder reviews");
        assertThat(goals(home)).isEmpty();
        assertThat(ofTheAccount())
                .extracting(GoalDTO::workspace)
                .containsOnly(
                        wholeWorkspace
                                ? new GoalWorkspaceDTO(true, null, null)
                                : new GoalWorkspaceDTO(false, "goals-deleted", "goals-deleted"));

        // Only the person says that it counts elsewhere too.
        var own = ofTheAccount().getLast();
        sayWhere(own, true, HttpStatus.OK);
        var free = ofTheAccount().getLast();
        assertThat(free.workspace()).isEqualTo(own.workspace());
        assertThat(goals(home)).containsExactly(free);
        assertThat(wordsForMentor(home, account)).containsExactly("Kinder reviews");
        sayWhere(free, false, HttpStatus.OK);
        assertThat(goals(home)).isEmpty();
    }

    /** An instance admin who is also an admin of the workspace of the goal. */
    @Test
    @WithAdminUser
    void shouldNotLetAnAdminSeeChangeOrDeleteTheGoalOfAnotherPerson() {
        var workspace = workspace("goals-admin");
        ensureMembership(
                workspace,
                userRepository.findByLogin("admin").orElseGet(() -> persistUser("admin")),
                Membership.WorkspaceRole.ADMIN);
        var goal = UUID.randomUUID();
        owner.update("""
                WITH person AS (INSERT INTO account (organization_id, display_name)
                                SELECT organization_id, 'Another person' FROM workspace WHERE id = ? RETURNING id)
                INSERT INTO plan_goal (id, account_id, words, workspace_id, started_by, state)
                SELECT ?, id, 'Small tests', ?, 'PERSON', 'ACTIVE' FROM person
                """, id(workspace), goal, id(workspace));

        assertThat(goals(workspace)).isEmpty();
        assertThat(ofTheAccount()).isEmpty();
        var change = new SaveGoalRequestDTO(1, Goal.State.ENDED, null, null, true);
        ofTheAccount(HttpMethod.PUT, "/" + goal, change, HttpStatus.CONFLICT);
        send(HttpMethod.PUT, workspace, "/" + goal, change, HttpStatus.CONFLICT);
        ofTheAccount(HttpMethod.DELETE, "/" + goal + "?revision=1", Map.of(), HttpStatus.CONFLICT);
        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM plan_goal WHERE id = ? AND revision = 1", Long.class, goal))
                .containsExactly(id(workspace));
    }

    @Test
    @WithMentorUser
    void shouldKeepAGoalInItsWorkspaceWhenThePersonTakesTheOutcomeOut() {
        var home = joined("goals-other");
        var workspace = joined("goals-taken-out");
        competency(workspace, TESTING, "Testing");
        add(workspace, new AddGoalRequestDTO("Small tests", TESTING, null));
        var tied = goals(workspace).getFirst();
        save(workspace, tied, new SaveGoalRequestDTO(tied.revision(), Goal.State.ACTIVE, null, "", null));

        assertThat(goals(workspace)).singleElement().satisfies(goal -> {
            assertThat(goal.words()).isEqualTo("Small tests");
            assertThat(goal.outcome()).isNull();
        });
        assertThat(goals(home)).isEmpty();

        // The same words are a new goal elsewhere, and no second one here.
        assertThat(add(workspace, new AddGoalRequestDTO("Small tests", null, null)))
                .hasSize(1);
        assertThat(add(home, new AddGoalRequestDTO("Small tests", null, null))).hasSize(1);
    }

    private List<GoalDTO> ofTheAccount() {
        return List.of(Objects.requireNonNull(client.get()
                .uri("/user/plans/goals")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(GoalDTO[].class)
                .returnResult()
                .getResponseBody()));
    }

    private void ofTheAccount(HttpMethod method, String path, Object body, HttpStatus expected) {
        client.method(method)
                .uri("/user/plans/goals" + path)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(expected);
    }

    /** What the routes never send, the database refuses too. */
    @Test
    @WithMentorUser
    void shouldRefuseARowThatBreaksARuleOfAGoal() {
        var workspace = joined("goals-rows");
        var other = workspace("goals-rows-other");
        long testing = competency(workspace, TESTING, "Testing");
        long practice = entry(workspace, "PRACTICE", "small-tests", "Small tests");
        add(workspace, new AddGoalRequestDTO(null, TESTING, null));
        long account = accountOfTheGoals();

        refused("ck_plan_goal_named", account, null, null, null);
        refused("ck_plan_goal_outcome", account, null, null, testing);
        refused("sfk_plan_goal_outcome", account, null, id(workspace), practice);
        refused("uk_plan_goal_active", account, "Words", id(workspace), testing);
        owner.update("UPDATE plan_goal SET state = 'ENDED'");
        refused("sfk_plan_goal_outcome", account, null, id(other), testing);
        assertThatThrownBy(() -> owner.update("UPDATE plan_goal SET everywhere = true"))
                .hasMessageContaining("ck_plan_goal_outcome");
        assertThatThrownBy(() -> owner.update("UPDATE plan_goal SET outcome_chosen_as = NULL"))
                .hasMessageContaining("ck_plan_goal_chosen_as");
        assertThatThrownBy(() -> owner.update("UPDATE plan_goal SET outcome_kind = 'RESOURCE'"))
                .hasMessageContaining("ck_plan_goal_kind");
    }

    private void refused(
            String rule, long account, @Nullable String words, @Nullable Long workspace, @Nullable Long outcome) {
        assertThatThrownBy(() -> owner.update(
                        """
                        INSERT INTO plan_goal
                            (id, account_id, words, workspace_id, outcome_id, outcome_chosen_as, started_by, state)
                        VALUES (?, ?, ?, ?, ?, ?, 'PERSON', 'ACTIVE')
                        """, UUID.randomUUID(), account, words, workspace, outcome, outcome == null ? null : "Testing"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(rule);
    }

    private static @Nullable String nameOf(GoalDTO goal) {
        var outcome = goal.outcome();
        return outcome == null ? null : outcome.name();
    }

    private static SaveGoalRequestDTO state(GoalDTO goal, Goal.State state) {
        return new SaveGoalRequestDTO(goal.revision(), state, null, null, null);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private Workspace workspace(String slug) {
        return createWorkspace(slug, slug, slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
    }

    private Workspace joined(String slug) {
        var workspace = workspace(slug);
        ensureMembership(
                workspace,
                userRepository.findByLogin("mentor").orElseGet(() -> persistUser("mentor")),
                Membership.WorkspaceRole.MEMBER);
        return workspace;
    }

    private long competency(Workspace workspace, String key, String name) {
        return entry(workspace, "COMPETENCY", key, name);
    }

    private long entry(Workspace workspace, String type, String key, String name) {
        return Objects.requireNonNull(owner.queryForObject("""
                WITH entry AS (
                    INSERT INTO learning_entry (workspace_id, type, position, key, state, current_version_id)
                    SELECT ?, t, CASE t WHEN 'COMPETENCY' THEN 0 END, ?, 'ACTIVE',
                        nextval(pg_get_serial_sequence('learning_entry_version', 'id'))
                    FROM (SELECT CAST(? AS text) AS t) AS given
                    RETURNING id, type, workspace_id, current_version_id),
                version AS (
                    INSERT INTO learning_entry_version
                        (id, workspace_id, learning_entry_id, type, source, page, number, name, summary, published_at)
                    SELECT current_version_id, workspace_id, id, type, CASE type WHEN 'PRACTICE' THEN 'PAGE' END,
                        CASE type WHEN 'PRACTICE' THEN 'How to do it.' END, 1, ?, 'What people learn.', now()
                    FROM entry)
                SELECT id FROM entry
                """, Long.class, id(workspace), key, type, name));
    }

    private List<GoalDTO> goals(Workspace workspace) {
        return read(HttpMethod.GET, workspace, "", null);
    }

    private List<GoalDTO> add(Workspace workspace, AddGoalRequestDTO goal) {
        return read(HttpMethod.POST, workspace, "", goal);
    }

    private void save(Workspace workspace, GoalDTO goal, SaveGoalRequestDTO change) {
        read(HttpMethod.PUT, workspace, "/" + goal.id(), change);
    }

    private List<GoalDTO> read(HttpMethod method, Workspace workspace, String goal, @Nullable Object body) {
        return List.of(Objects.requireNonNull(exchange(method, workspace, goal, body)
                .expectStatus()
                .isOk()
                .expectBody(GoalDTO[].class)
                .returnResult()
                .getResponseBody()));
    }

    private void send(HttpMethod method, Workspace workspace, String goal, @Nullable Object body, HttpStatus expected) {
        exchange(method, workspace, goal, body)
                .expectStatus()
                .isEqualTo(expected)
                .expectBody()
                .returnResult();
    }

    private WebTestClient.ResponseSpec exchange(
            HttpMethod method, Workspace workspace, String goal, @Nullable Object body) {
        var request = client.method(method)
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/plans/goals" + goal)
                .headers(TestAuthUtils.withCurrentUser());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        return request.exchange();
    }
}
