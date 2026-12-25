package de.tum.cit.aet.hephaestus.mentor.advice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.TeamAdvicePersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a person-data request lists and erases of a project team's guidance (TEAM-GUIDANCE § 5, rows G1 to G14). The
 * guidance is written with SQL, because nothing writes it yet.
 */
class TeamAdvicePersonDataIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ExportRunner exportRunner;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PlatformTransactionManager platformTransactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private TeamAdvicePersonDataCatalog catalog;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private DataSource dataSource;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long person;
    private long classmate;
    private UUID team;
    private long board;
    private long item;
    private UUID advice;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        person = account(course);
        classmate = account(course);
        team = teams.team(course, person, classmate);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        advice = teams.advice(
                course, team, Objects.requireNonNull(scenario.practice().getId()));
    }

    @Test
    void shouldListAndRedactTheGuidanceThatRestsOnThePersonsVersion() {
        UUID theirs = sourced(teams.version(course, board, person));
        UUID others = sourced(teams.version(course, board, classmate));
        var admin = new Account("Team guidance export operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());

        var listed = PersonDataBundles.of(
                        exportRunner,
                        personData,
                        platformTransactions,
                        personData.preview(adminId, person, List.of()).request().getId())
                .path("stores")
                .path("team_advice_revision");
        erase(store().select(scope(person)), person);

        assertThat(listed.size()).isOne();
        assertThat(listed.path(0).path("id").asString()).isEqualTo(theirs.toString());
        assertThat(listed.toString()).doesNotContain(TeamStorageData.GUIDANCE);
        assertRedacted(theirs);
        assertThat(text(others)).isEqualTo(TeamStorageData.GUIDANCE);
    }

    @Test
    void shouldRedactGuidanceThatRestsOnThePersonsVersionAndAnotherMembers() {
        UUID shared = teams.revision(course, team, advice);
        UUID mine = teams.version(course, board, person);
        UUID theirs = teams.version(course, board, classmate);
        source(shared, observed(mine), mine);
        source(shared, observed(theirs), theirs);

        erase(store().select(scope(person)), person);

        assertRedacted(shared);
    }

    @Test
    void shouldRedactGuidanceWrittenAfterThePreviewAndChangeNothingOnASecondRun() {
        UUID version = teams.version(course, board, person);
        var frozen = store().select(scope(person));
        UUID late = sourced(version);

        long first = erase(frozen, person);
        Object staleAt = row(late).get("stale_at");
        long second = erase(frozen, person);

        assertThat(frozen.rows()).isEmpty();
        assertThat(first).isOne();
        assertThat(second).isZero();
        assertThat(row(late)).containsEntry("text", null).containsEntry("stale_at", staleAt);
    }

    @Test
    void shouldNotSelectGuidanceThatRestsOnlyOnTheDecisionThePersonRecorded() {
        UUID version = teams.version(course, board, classmate);
        UUID read = sourced(version);
        teams.decisionSource(
                course,
                team,
                read,
                teams.decision(
                        course,
                        team,
                        version,
                        Objects.requireNonNull(scenario.practice().getId()),
                        person));

        assertThat(store().select(scope(person)).rows()).isEmpty();
        erase(store().select(scope(person)), person);
        assertThat(text(read)).isEqualTo(TeamStorageData.GUIDANCE);
    }

    @Test
    void shouldSelectNothingOfAnotherPersonOrOfARequestWithoutAnAccount() {
        sourced(teams.version(course, board, person));
        long stranger = account(course);

        assertThat(store().select(scope(stranger)).rows()).isEmpty();
        assertThat(store().select(new PersonScope(null, List.of(), List.of())).rows())
                .isEmpty();
    }

    @Test
    void shouldSelectNothingWhenTheVersionEndedOrAnotherErasureRedactedTheGuidance() {
        UUID withdrawn = teams.version(course, board, person);
        UUID left = sourced(withdrawn);
        UUID shared = teams.revision(course, team, advice);
        UUID mine = teams.version(course, board, person);
        UUID theirs = teams.version(course, board, classmate);
        source(shared, observed(mine), mine);
        source(shared, observed(theirs), theirs);

        // The classmate's erasure redacts the shared revision first; then the person's version is withdrawn.
        erase(store().select(scope(classmate)), classmate);
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", withdrawn);

        assertRedacted(left);
        assertRedacted(shared);
        assertThat(store().select(scope(person)).rows()).isEmpty();
        assertThat(erase(store().select(scope(person)), person)).isZero();
    }

    @Test
    void shouldFindNothingLeftWhenAnOlderReplicaRanTheAccountStepFirst() {
        UUID guidance = sourced(teams.version(course, board, person));
        var frozen = store().select(scope(person));

        // The account step of a replica without this store ends the person's versions, as an older release did.
        jdbc.update(
                "UPDATE team_item_version SET state = 'ERASED', submitted_by = NULL, title = NULL"
                        + " WHERE submitted_by = ?",
                person);

        assertThat(frozen.rows()).hasSize(1);
        assertRedacted(guidance);
        assertThat(store().select(scope(person)).rows()).isEmpty();
        assertThat(erase(frozen, person)).isZero();
    }

    @Test
    void shouldRedactGuidanceOnAVersionPastItsExpiryThatIsStillAvailable() {
        UUID version = teams.version(course, board, person);
        UUID late = sourced(version);
        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?", version);

        erase(store().select(scope(person)), person);

        assertRedacted(late);
    }

    @Test
    void shouldRedactThePersonsGuidanceInEveryWorkspace() {
        UUID here = sourced(teams.version(course, board, person));
        var elsewhere = data.scenario();
        Workspace other = elsewhere.workspace();
        memberships.createMembership(other, person, WorkspaceRole.MEMBER);
        UUID otherTeam = teams.team(other, person);
        long otherBoard = teams.teamItem(other, otherTeam, "team.board");
        long otherItem = teams.item(other, "team.board", otherBoard);
        UUID otherVersion = teams.version(other, otherBoard, person);
        UUID result = teams.result(
                elsewhere, "TEAM", otherTeam, "SUBMITTED_VERSION", otherItem, otherVersion.toString(), null);
        teams.link(other, result, otherTeam);
        UUID there = teams.revision(
                other,
                otherTeam,
                teams.advice(
                        other,
                        otherTeam,
                        Objects.requireNonNull(elsewhere.practice().getId())));
        teams.source(other, otherTeam, there, result, null, otherVersion);

        erase(store().select(scope(person)), person);

        assertRedacted(here);
        assertRedacted(there);
    }

    @Test
    void shouldCompleteAnErasureAndRemoveTheTextWhetherOrNotTheAdmittingReplicaKnewTheStore() {
        UUID known = sourced(teams.version(course, board, person));
        long other = account(course);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(course),
                team,
                other);
        UUID unknown = sourced(teams.version(course, board, other));
        var admin = new Account("Team guidance erasure operator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());

        UUID current = admitted(adminId, person, false);
        // An rc.25 replica admitted this one: its inventory had no team guidance key.
        UUID older = admitted(adminId, other, true);
        personData.run(current);
        personData.run(older);

        assertThat(personData.get(current).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(personData.get(older).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertRedacted(known);
        assertRedacted(unknown);
    }

    @Test
    void shouldTakeTheTeamRedactionLockOnlyWhenTheErasureRemovesText() throws Exception {
        UUID guidance = sourced(teams.version(course, board, person));
        try (var other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            transactions.executeWithoutResult(status -> {
                store().erase(store().select(scope(classmate)), scope(classmate));
                assertThat(lockFree(other))
                        .as("an erasure that removes no text takes no lock")
                        .isTrue();
                store().erase(store().select(scope(person)), scope(person));
                assertThat(lockFree(other))
                        .as("an erasure that removes text holds the lock")
                        .isFalse();
            });
        }
        assertRedacted(guidance);
    }

    /**
     * The pass holds the person-data copy fence, and a holder of the lock may wait for that fence: PostgreSQL sees no
     * cycle, so the step gives up within the bound, the pass defers it, and a later pass redacts.
     */
    @Test
    void shouldGiveUpOnAHeldLockWithinTheBoundAndRedactOnceItIsFree() throws Exception {
        UUID guidance = sourced(teams.version(course, board, person));
        try (var holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (var statement = holder.createStatement()) {
                statement.execute("SELECT public.lock_team_redaction()");
            }
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                        jdbc.execute("SET LOCAL lock_timeout = '200ms'");
                        store().erase(store().select(scope(person)), scope(person));
                    }))
                    .isInstanceOf(CannotAcquireLockException.class);
            assertThat(text(guidance)).as("a step that gave up changes nothing").isNotNull();
            holder.rollback();
        }

        assertThat(erase(store().select(scope(person)), person)).isEqualTo(1L);
        assertRedacted(guidance);
    }

    /** Whether another session could take the team redaction lock now; its probe ends with its rollback. */
    private static boolean lockFree(Connection other) {
        try (var statement = other.createStatement();
                var result = statement.executeQuery(
                        "SELECT pg_try_advisory_xact_lock(hashtextextended('team-redaction', 0))")) {
            result.next();
            boolean free = result.getBoolean(1);
            other.rollback();
            return free;
        } catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
    }

    /** A confirmed erasure of the account; {@code withoutStore} removes this store's key, as a replica before it. */
    private UUID admitted(long adminId, long account, boolean withoutStore) {
        var preview = personData.preview(adminId, account, List.of());
        UUID id = preview.request().getId();
        personData.requestErasure(id, adminId, true, false);
        if (withoutStore) {
            var selections =
                    mapper.readValue(Objects.requireNonNull(preview.request().getSelectionsJson()), ObjectNode.class);
            selections.remove("team_advice_revision");
            jdbc.update("UPDATE person_data_request SET selections_json=? WHERE id=?", selections.toString(), id);
        }
        return id;
    }

    private PersonDataContributor store() {
        return catalog.contributors().getFirst();
    }

    private long erase(PersonDataSelection frozen, long account) {
        return Objects.requireNonNull(transactions.execute(status -> store().erase(frozen, scope(account))));
    }

    /** A revision whose one source is a team result on {@code version}. */
    private UUID sourced(UUID version) {
        UUID revision = teams.revision(course, team, advice);
        source(revision, observed(version), version);
        return revision;
    }

    private void source(UUID revision, UUID result, UUID version) {
        teams.source(course, team, revision, result, null, version);
    }

    /** A team review's result on {@code version}, linked to the team. */
    private UUID observed(UUID version) {
        UUID result = teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        teams.link(course, result, team);
        return result;
    }

    private void assertRedacted(UUID revision) {
        assertThat(row(revision)).containsEntry("text", null);
        assertThat(row(revision).get("stale_at")).isNotNull();
    }

    private @Nullable String text(UUID revision) {
        return jdbc.queryForObject("SELECT text FROM team_advice_revision WHERE id = ?", String.class, revision);
    }

    private Map<String, @Nullable Object> row(UUID revision) {
        return jdbc.queryForMap("SELECT text, stale_at FROM team_advice_revision WHERE id = ?", revision);
    }

    private static PersonScope scope(long account) {
        return new PersonScope(account, List.of(), List.of());
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private long account(Workspace workspace) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, WorkspaceRole.MEMBER);
        return id;
    }
}
