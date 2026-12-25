package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which team decisions the database admits, how a record stays, and how it goes (TEAM-STORAGE rows T1 to T25). The
 * rows are written with SQL, because nothing writes them yet.
 */
class TeamDecisionStorageIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ApplicationContext beans;

    /** The store of the decisions, and the account. */
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private PracticeVersionService practices;

    private Workspace course;
    private long practice;
    private long author;
    private UUID team;
    private long board;
    private UUID version;

    @BeforeEach
    void setUp() {
        personData = TestErasure.of(beans).only("team_decision", "account").build();
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        course = scenario.workspace();
        practice = Objects.requireNonNull(scenario.practice().getId());
        author = account(Account.Status.ACTIVE);
        team = team(author);
        board = item(team, "team.board");
        version = version(board, author);
    }

    @Test
    void shouldAdmitADecisionOnAVersionOfTheTeamsItem() {
        UUID id = first("key:a");

        assertThat(row(id)).containsEntry("state", "OPEN").containsEntry("decided_by", author);
    }

    @Test
    void shouldRefuseAVersionOrPracticeOutsideTheTeamAndWorkspace() {
        long classmate = account(Account.Status.ACTIVE);
        UUID otherTeam = team(classmate);
        UUID foreign = version(item(otherTeam, "team.board"), classmate);

        assertRefused(() -> insert(UUID.randomUUID(), null, null, foreign, practice, "key:a", author));
        assertRefused(() -> insert(UUID.randomUUID(), null, null, UUID.randomUUID(), practice, "key:a", author));
        assertRefused(() -> insert(UUID.randomUUID(), null, null, version, 999_999_999L, "key:a", author));
    }

    @Test
    void shouldSupersedeOnlyARecordOfTheSameProblemAndChain() {
        UUID earlier = first("key:a");
        long otherPractice = Objects.requireNonNull(practices
                .create(new PracticeVersionService.NewPractice(
                        id(course),
                        "other-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind("scm.pull_request"),
                        DefinitionTestFixtures.definition(),
                        null,
                        0,
                        author))
                .getId());
        UUID otherItemVersion = version(item(team, "team.board"), author);

        assertRefused(() -> insert(UUID.randomUUID(), earlier, earlier, version, practice, "key:b", author));
        assertRefused(() -> insert(UUID.randomUUID(), earlier, earlier, version, otherPractice, "key:a", author));
        assertRefused(() -> insert(UUID.randomUUID(), earlier, earlier, otherItemVersion, practice, "key:a", author));
        assertRefused(() -> insert(UUID.randomUUID(), UUID.randomUUID(), earlier, version, practice, "key:a", author));
        UUID later = next(earlier);
        assertThat(row(later)).containsEntry("root_id", earlier).containsEntry("supersedes_id", earlier);
    }

    @Test
    void shouldSupersedeARecordOnceAndOnlyInItsTeam() {
        UUID earlier = first("key:a");
        next(earlier);
        long classmate = account(Account.Status.ACTIVE);
        UUID otherTeam = team(classmate);
        UUID theirVersion = version(item(otherTeam, "team.board"), classmate);

        assertRefused(() -> insert(UUID.randomUUID(), earlier, earlier, version, practice, "key:a", author));
        assertRefused(() ->
                insertIn(otherTeam, UUID.randomUUID(), earlier, earlier, theirVersion, practice, "key:a", classmate));
    }

    @Test
    void shouldRefuseEveryChangeButDroppingTheAuthor() {
        UUID id = first("key:a");
        long classmate = account(Account.Status.ACTIVE);
        addToTeam(team, classmate);

        for (String change : List.of(
                "id = gen_random_uuid()",
                "team_id = gen_random_uuid()",
                "root_id = gen_random_uuid()",
                "supersedes_id = gen_random_uuid()",
                "version_id = gen_random_uuid()",
                "practice_id = practice_id + 1",
                "problem_identity = 'key:b'",
                "state = 'DISMISSED'",
                "note = 'Changed'",
                "decided_at = decided_at + interval '1 minute'",
                "decided_by = " + classmate)) {
            assertRefused(() -> set(id, change));
        }
        assertThat(set(id, "decided_by = NULL")).isOne();
        assertRefused(() -> set(id, "decided_by = " + author));
    }

    @Test
    void shouldKeepTheRecordAndDropTheAuthorOnErasure() {
        UUID id = first("key:a");
        var before = row(id);

        var erasure = TestErasure.of(beans)
                .only("team_decision", "account")
                .firstLook(Duration.ZERO)
                .build();
        ErasureFixtures.eraseAccount(erasure, author);

        var after = row(id);
        assertThat(after.get("decided_by")).isNull();
        before.remove("decided_by");
        after.remove("decided_by");
        assertThat(after).isEqualTo(before);
    }

    @Test
    void shouldDetachTheAuthorWhenTheAccountRowGoes() {
        long classmate = account(Account.Status.ACTIVE);
        addToTeam(team, classmate);
        UUID id = UUID.randomUUID();
        insert(id, id, null, version, practice, "key:a", classmate);

        // The membership restricts the account row; its end removes the team membership with it.
        jdbc.update("DELETE FROM membership WHERE workspace_id = ? AND account_id = ?", id(course), classmate);
        jdbc.update("DELETE FROM account WHERE id = ?", classmate);

        assertThat(row(id).get("decided_by")).isNull();
    }

    @Test
    void shouldKeepTheRecordWhenItsVersionEndsOrItsTeamIsRemoved() {
        UUID id = first("key:a");
        var before = row(id);

        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ? AND workspace_id = ?",
                version,
                id(course));
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", team, id(course));

        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void shouldHoldNoKeyThatADeletedResultProblemReviewOrPracticeCascadesThrough() {
        var keys = jdbc.queryForList(
                "SELECT c.conname, f.relname FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid"
                        + " JOIN pg_class f ON f.oid = c.confrelid WHERE t.relname = 'team_decision' AND c.contype = 'f'"
                        + " ORDER BY c.conname");

        assertThat(keys)
                .extracting(key -> key.get("conname") + "->" + key.get("relname"))
                .containsExactly(
                        "sfk_team_decision_author->account",
                        "sfk_team_decision_supersedes->team_decision",
                        "sfk_team_decision_team->project_team");
    }

    @Test
    void shouldDeleteAWholeChainWithItsTeamOrWorkspace() {
        UUID first = first("key:a");
        next(next(first));
        UUID kept = first("key:b");
        UUID otherTeam = team(author);
        UUID theirs = insertIn(otherTeam, version(item(otherTeam, "team.board"), author), "key:a");

        jdbc.update("DELETE FROM project_team WHERE id = ? AND workspace_id = ?", team, id(course));

        assertThat(count(first)).isZero();
        assertThat(count(kept)).isZero();
        assertThat(count(theirs)).isOne();

        UUID chain = insertIn(otherTeam, version(item(otherTeam, "team.board"), author), "key:c");
        next(otherTeam, chain);
        lifecycle.purgeWorkspace(course.getWorkspaceSlug());
        assertThat(count(chain)).isZero();
    }

    @Test
    void shouldRefuseABadStateNoteOrIdentity() {
        assertRefused(() -> insertWith(UUID.randomUUID(), "'MAYBE'", "'A note'", "'key:a'", author));
        assertRefused(() -> insertWith(UUID.randomUUID(), "'OPEN'", "''", "'key:a'", author));
        assertRefused(() -> insertWith(UUID.randomUUID(), "'OPEN'", "repeat('n', 2001)", "'key:a'", author));
        assertRefused(() -> insertWith(UUID.randomUUID(), "'OPEN'", "NULL", "''", author));
        assertRefused(() -> insertWith(UUID.randomUUID(), "'OPEN'", "NULL", "repeat('k', 513)", author));
    }

    @Test
    void shouldRefuseADecisionWithoutAnActiveCurrentMemberOfAStandingTeam() {
        long outsider = account(Account.Status.ACTIVE);
        join(outsider);
        long blocked = account(Account.Status.BLOCKED);
        join(blocked);
        addToTeam(team, blocked);

        assertRefused(() -> insertWith(UUID.randomUUID(), "'OPEN'", "NULL", "'key:a'", null));
        assertRefused(() -> insert(UUID.randomUUID(), null, null, version, practice, "key:a", outsider));
        assertRefused(() -> insert(UUID.randomUUID(), null, null, version, practice, "key:a", blocked));
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", team, id(course));
        assertRefused(() -> insert(UUID.randomUUID(), null, null, version, practice, "key:a", author));
    }

    @Test
    void shouldDropTheAuthorOfADecisionThatIsInsertedWhileTheAccountIsErased() throws Exception {
        UUID id = UUID.randomUUID();
        var recording = HeldTransaction.holdIn(
                transactions, jdbc, () -> insert(id, id, null, version, practice, "key:a", author));

        var erasure = CompletableFuture.runAsync(() -> personData.eraseForAccount(author), Thread::startVirtualThread);
        recording.commitAfter(erasure);
        erasure.join();
        ErasureFixtures.goOnPastOpenWrites(personData, author);

        assertThat(count(id)).isOne();
        assertThat(row(id).get("decided_by")).isNull();
    }

    @Test
    void shouldRefuseAFirstRecordThatIsNotItsOwnRoot() {
        assertRefused(() -> insert(UUID.randomUUID(), UUID.randomUUID(), null, version, practice, "key:a", author));
    }

    @Test
    void shouldDeleteNoRecordWhileItsTeamStands() {
        UUID earlier = first("key:a");
        UUID head = next(earlier);

        assertRefused(() -> jdbc.update("DELETE FROM team_decision WHERE id = ?", earlier));
        assertRefused(() -> jdbc.update("DELETE FROM team_decision WHERE id = ?", head));
        assertThat(count(earlier) + count(head)).isEqualTo(2);
    }

    @Test
    void shouldRefuseASelfReferenceOrACycleInOneInsert() {
        UUID id = UUID.randomUUID();
        assertRefused(() -> insert(id, id, id, version, practice, "key:a", author));

        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertRefused(() -> jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, supersedes_id, version_id, practice_id,"
                        + " problem_identity, state, decided_by, decided_at) VALUES"
                        + " (?, ?, ?, ?, ?, ?, ?, 'key:a', 'OPEN', ?, now()),"
                        + " (?, ?, ?, ?, ?, ?, ?, 'key:a', 'OPEN', ?, now())",
                a,
                id(course),
                team,
                b,
                b,
                version,
                practice,
                author,
                b,
                id(course),
                team,
                a,
                a,
                version,
                practice,
                author));
    }

    private UUID first(String identity) {
        UUID id = UUID.randomUUID();
        insert(id, id, null, version, practice, identity, author);
        return id;
    }

    private UUID next(UUID earlier) {
        return next(team, earlier);
    }

    private UUID next(UUID teamId, UUID earlier) {
        var row = row(earlier);
        UUID id = UUID.randomUUID();
        insertIn(
                teamId,
                id,
                (UUID) Objects.requireNonNull(row.get("root_id")),
                earlier,
                (UUID) Objects.requireNonNull(row.get("version_id")),
                (Long) Objects.requireNonNull(row.get("practice_id")),
                (String) Objects.requireNonNull(row.get("problem_identity")),
                author);
        return id;
    }

    private UUID insertIn(UUID teamId, UUID versionId, String identity) {
        UUID id = UUID.randomUUID();
        insertIn(teamId, id, id, null, versionId, practice, identity, author);
        return id;
    }

    private void insert(
            UUID id,
            @Nullable UUID root,
            @Nullable UUID supersedes,
            UUID versionId,
            long practiceId,
            String identity,
            @Nullable Long decidedBy) {
        insertIn(team, id, root, supersedes, versionId, practiceId, identity, decidedBy);
    }

    private UUID insertIn(
            UUID teamId,
            UUID id,
            @Nullable UUID root,
            @Nullable UUID supersedes,
            UUID versionId,
            long practiceId,
            String identity,
            @Nullable Long decidedBy) {
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, supersedes_id, version_id, practice_id,"
                        + " problem_identity, state, note, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', 'We keep it as it is', ?, now())",
                id,
                id(course),
                teamId,
                root == null ? id : root,
                supersedes,
                versionId,
                practiceId,
                identity,
                decidedBy);
        return id;
    }

    /** A first record with these literal SQL values for state, note and identity. */
    private void insertWith(UUID id, String state, String note, String identity, @Nullable Long decidedBy) {
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id,"
                        + " problem_identity, state, note, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, ?, "
                        + identity + ", " + state + ", " + note + ", ?, now())",
                id,
                id(course),
                team,
                id,
                version,
                practice,
                decidedBy);
    }

    private int set(UUID id, String change) {
        return jdbc.update("UPDATE team_decision SET " + change + " WHERE id = ?", id);
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap("SELECT * FROM team_decision WHERE id = ?", id);
    }

    private long count(UUID id) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_decision WHERE id = ?", Long.class, id));
    }

    private static void assertRefused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private long account(Account.Status status) {
        return Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
    }

    private void join(long account) {
        memberships.createMembership(course, account, WorkspaceRole.MEMBER);
    }

    /** A team of these accounts, who join the workspace first. */
    private UUID team(long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(course));
        for (long account : accountIds) addToTeam(id, account);
        return id;
    }

    private void addToTeam(UUID teamId, long account) {
        if (Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Long.class,
                        id(course),
                        account))
                == 0) join(account);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(course),
                teamId,
                account);
    }

    private long item(UUID teamId, String kind) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class,
                id(course),
                teamId,
                kind));
    }

    private UUID version(long item, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, (SELECT count(*) + 1 FROM"
                        + " team_item_version WHERE item_id = ? AND workspace_id = ?), ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                id,
                id(course),
                item,
                item,
                id(course),
                account);
        return id;
    }
}
