package de.tum.cit.aet.hephaestus.profile;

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
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalWorkspaceDTO;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoal;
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

/** What a member has in focus in a workspace. */
@OwnerScope.StoredOwnerOperation
class WorkspaceGoalsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TESTING = "testing";

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    WebTestClient client;

    @Autowired
    WorkspaceLifecycleService lifecycle;

    @Autowired
    Profiles profiles;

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
    void shouldShowOnlyTheGoalsOfThisWorkspaceAndThoseWithoutAnOutcome() {
        var one = joined("goals-one");
        var two = joined("goals-two");
        competency(one, TESTING, "Testing in one");
        competency(two, TESTING, "Testing in two");
        competency(two, "reviews", "Reviews");
        add(one, new AddLearningGoalDTO(null, TESTING));
        add(two, new AddLearningGoalDTO(null, TESTING));
        var inOne = add(one, new AddLearningGoalDTO("Ask sooner", null));

        assertThat(inOne)
                .extracting(LearningGoalDTO::words, WorkspaceGoalsIntegrationTest::nameOf)
                .containsExactly(tuple(null, "Testing in one"), tuple("Ask sooner", null));
        assertThat(goals(two))
                .extracting(WorkspaceGoalsIntegrationTest::nameOf)
                .containsExactly("Testing in two", null);

        // Neither the outcome nor the goal of the other workspace can be used from here.
        send(HttpMethod.POST, one, "", new AddLearningGoalDTO(null, "reviews"), HttpStatus.NOT_FOUND);
        var ofTwo = goals(two).getFirst();
        send(HttpMethod.PUT, one, "/" + ofTwo.id(), state(ofTwo, LearningGoal.State.ENDED), HttpStatus.CONFLICT);
        assertThat(goals(two).getFirst()).isEqualTo(ofTwo);
    }

    @Test
    @WithMentorUser
    void shouldGiveTheMentorAGoalWithAnOutcomeOnlyInTheWorkspaceOfTheOutcome() {
        var one = joined("goals-mentor-one");
        var two = joined("goals-mentor-two");
        competency(one, TESTING, "Testing");
        add(one, new AddLearningGoalDTO("Smaller tests", TESTING));
        var tied = goals(one).getFirst();
        add(two, new AddLearningGoalDTO("Ask sooner", null));
        long account = Objects.requireNonNull(
                owner.queryForObject("SELECT DISTINCT account_id FROM learning_goal", Long.class));

        assertThat(wordsForMentor(one, account)).containsExactly("Smaller tests", "Ask sooner");
        assertThat(wordsForMentor(two, account)).containsExactly("Ask sooner");

        profiles.saveGoalFromSession(id(two), account, tied.id(), "call", "Other words", "ended");
        assertThat(goals(one).getFirst()).isEqualTo(tied);
        profiles.saveGoalFromSession(id(one), account, tied.id(), "call", "Other words", "reached");
        assertThat(wordsForMentor(one, account)).containsExactly("Other words", "Ask sooner");
    }

    private List<String> wordsForMentor(Workspace workspace, long account) {
        return profiles.forSession(id(workspace), account).goals().stream()
                .map(LearningGoalDTO::words)
                .toList();
    }

    @Test
    @WithMentorUser
    void shouldKeepOneActiveGoalForAnOutcome() {
        var workspace = joined("goals-single");
        competency(workspace, TESTING, "Testing");
        add(workspace, new AddLearningGoalDTO(null, TESTING));
        // The answer got lost, and the browser sends the same again.
        var goal = assertThat(add(workspace, new AddLearningGoalDTO(null, TESTING)))
                .singleElement()
                .actual();

        send(HttpMethod.POST, workspace, "", new AddLearningGoalDTO("Small tests", TESTING), HttpStatus.CONFLICT);

        save(workspace, goal, state(goal, LearningGoal.State.REACHED));
        add(workspace, new AddLearningGoalDTO("Small tests", TESTING));
        var reached = goals(workspace).getFirst();
        assertThat(reached.state()).isEqualTo(LearningGoal.State.REACHED);
        assertThat(nameOf(reached)).isEqualTo("Testing");
        send(
                HttpMethod.PUT,
                workspace,
                "/" + reached.id(),
                state(reached, LearningGoal.State.ACTIVE),
                HttpStatus.CONFLICT);
    }

    @Test
    @WithMentorUser
    void shouldRefuseWhoIsNoMemberAndAnEmptyGoal() {
        var member = joined("goals-member");
        var foreign = workspace("goals-foreign");

        send(HttpMethod.GET, foreign, "", null, HttpStatus.NOT_FOUND);
        send(HttpMethod.POST, foreign, "", new AddLearningGoalDTO("Mine", null), HttpStatus.NOT_FOUND);
        send(HttpMethod.POST, member, "", new AddLearningGoalDTO(" ", null), HttpStatus.BAD_REQUEST);
        assertThat(goals(member)).isEmpty();
    }

    /** Both reach the goal and the ready export of its person. */
    @Test
    @WithMentorUser
    void shouldNotStopTheDeletionOfAWorkspaceWhenAGoalForItsOutcomeChangesAtTheSameTime() {
        var workspace = joined("goals-met");
        competency(workspace, TESTING, "Testing");
        add(workspace, new AddLearningGoalDTO("Smaller tests", TESTING));
        var goal = goals(workspace).getFirst().id();
        long account = Objects.requireNonNull(owner.queryForObject("SELECT account_id FROM learning_goal", Long.class));
        Supplier<Boolean> change = () -> {
            try {
                profiles.saveGoalFromSession(id(workspace), account, goal, "call", "Smaller tests", "reached");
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
                            UPDATE learning_goal SET workspace_id = ?, outcome_id = ?,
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
                Tx.stopping(change, "update learning_goal"),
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
        add(workspace, new AddLearningGoalDTO("Small tests", TESTING));
        add(workspace, new AddLearningGoalDTO(null, "reviews"));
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
        save(
                workspace,
                chosen,
                new SaveLearningGoalDTO(chosen.revision(), LearningGoal.State.REACHED, null, "reviews"));
        long shown = goals(workspace).getLast().revision();

        if (wholeWorkspace)
            transactions.executeWithoutResult(status -> {
                owners.ofWorkspaceJob(id(workspace));
                purgeIdle(lifecycle, workspace.getWorkspaceSlug());
            });
        else owner.update("DELETE FROM learning_entry WHERE id IN (?, ?)", testing, reviews);

        assertThat(ofTheAccount())
                .extracting(
                        LearningGoalDTO::words,
                        LearningGoalDTO::state,
                        LearningGoalDTO::outcomeChosenAs,
                        LearningGoalDTO::outcome)
                .containsExactly(
                        tuple("Small tests", LearningGoal.State.ACTIVE, null, null),
                        tuple("Reviews", LearningGoal.State.REACHED, null, null));
        // No other workspace gets them, neither its page nor its Mentor.
        long account = Objects.requireNonNull(
                owner.queryForObject("SELECT DISTINCT account_id FROM learning_goal", Long.class));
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
                "/goals/" + kept.id(),
                new SaveLearningGoalDTO(shown, LearningGoal.State.ACTIVE, "Kinder reviews", null),
                HttpStatus.CONFLICT);
        ofTheAccount(
                HttpMethod.PUT,
                "/goals/" + kept.id(),
                new SaveLearningGoalDTO(kept.revision(), LearningGoal.State.ACTIVE, "Kinder reviews", null),
                HttpStatus.OK);
        assertThat(ofTheAccount().getLast().words()).isEqualTo("Kinder reviews");
        assertThat(goals(home)).isEmpty();
        assertThat(ofTheAccount())
                .extracting(LearningGoalDTO::workspace)
                .containsOnly(
                        wholeWorkspace
                                ? new LearningGoalWorkspaceDTO(true, null, null)
                                : new LearningGoalWorkspaceDTO(false, "goals-deleted", "goals-deleted"));

        // Only the person ends the tie. Then the goal is theirs everywhere.
        var own = ofTheAccount().getLast();
        keepAsOwn(own, own.revision() - 1, HttpStatus.CONFLICT);
        keepAsOwn(own, own.revision(), HttpStatus.OK);
        var free = ofTheAccount().getLast();
        assertThat(free.workspace()).isNull();
        assertThat(goals(home)).containsExactly(free);
        assertThat(wordsForMentor(home, account)).containsExactly("Kinder reviews");
        // The answer got lost, and the browser sends the same again.
        keepAsOwn(own, own.revision(), HttpStatus.OK);
        assertThat(ofTheAccount().getLast()).isEqualTo(free);
        assertThat(ofTheAccount().getFirst().workspace()).isNotNull();
    }

    private void keepAsOwn(LearningGoalDTO goal, long revision, HttpStatus expected) {
        ofTheAccount(HttpMethod.POST, "/goals/" + goal.id() + "/keep-own?revision=" + revision, Map.of(), expected);
    }

    /** An instance admin who is also an admin of the workspace of the goal. */
    @Test
    @WithAdminUser
    void shouldNotLetAnAdminSeeFreeOrDeleteTheGoalOfAnotherPerson() {
        var workspace = workspace("goals-admin");
        ensureMembership(
                workspace,
                userRepository.findByLogin("admin").orElseGet(() -> persistUser("admin")),
                Membership.WorkspaceRole.ADMIN);
        var goal = UUID.randomUUID();
        owner.update("""
                WITH person AS (INSERT INTO account (organization_id, display_name)
                                SELECT organization_id, 'Another person' FROM workspace WHERE id = ? RETURNING id)
                INSERT INTO learning_goal (id, account_id, words, workspace_id, started_by, state)
                SELECT ?, id, 'Small tests', ?, 'PERSON', 'ACTIVE' FROM person
                """, id(workspace), goal, id(workspace));

        assertThat(goals(workspace)).isEmpty();
        assertThat(ofTheAccount()).isEmpty();
        ofTheAccount(HttpMethod.POST, "/goals/" + goal + "/keep-own?revision=1", Map.of(), HttpStatus.CONFLICT);
        ofTheAccount(HttpMethod.DELETE, "/goals/" + goal + "?revision=1", Map.of(), HttpStatus.CONFLICT);
        assertThat(owner.queryForList(
                        "SELECT workspace_id FROM learning_goal WHERE id = ? AND revision = 1", Long.class, goal))
                .containsExactly(id(workspace));
    }

    @Test
    @WithMentorUser
    void shouldKeepAGoalInItsWorkspaceWhenThePersonTakesTheOutcomeOut() {
        var home = joined("goals-other");
        var workspace = joined("goals-taken-out");
        competency(workspace, TESTING, "Testing");
        add(workspace, new AddLearningGoalDTO("Small tests", TESTING));
        var tied = goals(workspace).getFirst();
        keepAsOwn(tied, tied.revision(), HttpStatus.CONFLICT);

        save(workspace, tied, new SaveLearningGoalDTO(tied.revision(), LearningGoal.State.ACTIVE, null, ""));

        assertThat(goals(workspace)).singleElement().satisfies(goal -> {
            assertThat(goal.words()).isEqualTo("Small tests");
            assertThat(goal.outcome()).isNull();
        });
        assertThat(goals(home)).isEmpty();

        // The same words are a new goal elsewhere, and no second one here.
        assertThat(add(workspace, new AddLearningGoalDTO("Small tests", null))).hasSize(1);
        assertThat(add(home, new AddLearningGoalDTO("Small tests", null))).hasSize(1);
    }

    private List<LearningGoalDTO> ofTheAccount() {
        return Objects.requireNonNull(client.get()
                        .uri("/user/profile")
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(ProfileDTO.class)
                        .returnResult()
                        .getResponseBody())
                .goals();
    }

    private void ofTheAccount(HttpMethod method, String path, Object body, HttpStatus expected) {
        client.method(method)
                .uri("/user/profile" + path)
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
        add(workspace, new AddLearningGoalDTO(null, TESTING));
        long account = Objects.requireNonNull(owner.queryForObject("SELECT account_id FROM learning_goal", Long.class));

        refused("ck_learning_goal_named", account, null, null, null);
        refused("ck_learning_goal_outcome", account, null, null, testing);
        refused("sfk_learning_goal_outcome", account, null, id(workspace), practice);
        refused("uk_learning_goal_active", account, "Words", id(workspace), testing);
        owner.update("UPDATE learning_goal SET state = 'ENDED'");
        refused("sfk_learning_goal_outcome", account, null, id(other), testing);
        assertThatThrownBy(() -> owner.update("UPDATE learning_goal SET outcome_chosen_as = NULL"))
                .hasMessageContaining("ck_learning_goal_chosen_as");
        assertThatThrownBy(() -> owner.update("UPDATE learning_goal SET outcome_kind = 'RESOURCE'"))
                .hasMessageContaining("ck_learning_goal_kind");
    }

    private void refused(
            String rule, long account, @Nullable String words, @Nullable Long workspace, @Nullable Long outcome) {
        assertThatThrownBy(() -> owner.update(
                        """
                        INSERT INTO learning_goal
                            (id, account_id, words, workspace_id, outcome_id, outcome_chosen_as, started_by, state)
                        VALUES (?, ?, ?, ?, ?, ?, 'PERSON', 'ACTIVE')
                        """, UUID.randomUUID(), account, words, workspace, outcome, outcome == null ? null : "Testing"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(rule);
    }

    private static @Nullable String nameOf(LearningGoalDTO goal) {
        var outcome = goal.outcome();
        return outcome == null ? null : outcome.name();
    }

    private static SaveLearningGoalDTO state(LearningGoalDTO goal, LearningGoal.State state) {
        return new SaveLearningGoalDTO(goal.revision(), state, null, null);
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

    private List<LearningGoalDTO> goals(Workspace workspace) {
        return read(HttpMethod.GET, workspace, "", null);
    }

    private List<LearningGoalDTO> add(Workspace workspace, AddLearningGoalDTO goal) {
        return read(HttpMethod.POST, workspace, "", goal);
    }

    private void save(Workspace workspace, LearningGoalDTO goal, SaveLearningGoalDTO change) {
        read(HttpMethod.PUT, workspace, "/" + goal.id(), change);
    }

    private List<LearningGoalDTO> read(HttpMethod method, Workspace workspace, String goal, @Nullable Object body) {
        return List.of(Objects.requireNonNull(exchange(method, workspace, goal, body)
                .expectStatus()
                .isOk()
                .expectBody(LearningGoalDTO[].class)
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
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/profile/goals" + goal)
                .headers(TestAuthUtils.withCurrentUser());
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        return request.exchange();
    }
}
