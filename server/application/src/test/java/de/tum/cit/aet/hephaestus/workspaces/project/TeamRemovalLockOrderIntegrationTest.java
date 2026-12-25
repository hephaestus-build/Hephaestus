package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Every removal that ends several submitted versions takes them in id order, as a writer that holds several does, so
 * the two cannot deadlock. A departure ends no version but deletes the notes of several, so it takes them in id order
 * too. The rows are written with SQL, because nothing writes them yet.
 */
class TeamRemovalLockOrderIntegrationTest extends BaseIntegrationTest {

    private final long versions = Unique.id();

    /** The version a writer takes first. */
    private final UUID first = new UUID(versions, 1);

    /** The version a writer takes second. It is written first, so a scan reaches it before the other. */
    private final UUID second = new UUID(versions, 2);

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

    private long workspace;
    private long student;
    private UUID team;
    private long board;

    @BeforeEach
    void setUp() {
        Workspace course = data.scenario().workspace();
        workspace = Objects.requireNonNull(course.getId());
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace,
                team,
                student);
        board = item();
    }

    @Test
    void shouldHoldNoLaterVersionWhileAnItemRemovalWaits() throws Exception {
        version(second, board, 1);
        version(first, board, 2);

        assertWaitsAtTheFirstVersion(() -> jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", board));
    }

    /** The removal reaches the items in their order, and the later item holds the version that a writer takes first. */
    @Test
    void shouldLockEveryVersionOfARemovedTeamBeforeItEndsOne() throws Exception {
        long design = item();
        version(second, board, 1);
        version(first, design, 1);

        assertWaitsAtTheFirstVersion(
                () -> jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team));
    }

    @Test
    void shouldHoldNoLaterVersionWhileAnEndedMembershipWaits() throws Exception {
        version(second, board, 1);
        version(first, board, 2);

        assertDepartureWaitsAtTheFirstVersion(() -> memberships.leave(workspace, student));
    }

    /** One membership's end takes each team's versions, so the later team can hold the first version. */
    @Test
    void shouldLockTheVersionsOfEveryTeamBeforeAnEndedMembershipDeletesOne() throws Exception {
        UUID other = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Mugs', now())",
                other,
                workspace);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace,
                other,
                student);
        version(second, board, 1);
        version(first, item(other), 1);

        assertDepartureWaitsAtTheFirstVersion(() -> memberships.leave(workspace, student));
    }

    @Test
    void shouldHoldNoLaterVersionWhileADeletedTeamMembershipWaits() throws Exception {
        version(second, board, 1);
        version(first, board, 2);

        assertDepartureWaitsAtTheFirstVersion(() ->
                jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, student));
    }

    /**
     * Holds the first version as a writer does, starts the removal, and while it waits takes the second version too. A
     * removal that held the second one there would deadlock with that writer.
     */
    private void assertWaitsAtTheFirstVersion(Runnable removal) throws Exception {
        var writer = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList(
                        "SELECT id FROM team_item_version WHERE id = ? AND workspace_id = ? FOR SHARE",
                        first,
                        workspace));
        var removing = CompletableFuture.runAsync(removal, Thread::startVirtualThread);

        writer.commitAfter(removing, () -> {
            assertThat(removing).as("the removal waits for the writer").isNotDone();
            transactions.executeWithoutResult(status -> jdbc.queryForList(
                    "SELECT id FROM team_item_version WHERE id = ? AND workspace_id = ? FOR SHARE NOWAIT",
                    second,
                    workspace));
        });
        removing.get(20, TimeUnit.SECONDS);

        assertThat(jdbc.queryForList(
                        "SELECT state FROM team_item_version WHERE workspace_id = ?", String.class, workspace))
                .isEqualTo(List.of("WITHDRAWN", "WITHDRAWN"));
    }

    /**
     * Holds the first version as a writer that ends it does, starts the departure, and while it waits takes the second
     * version too. A departure that held the second one there would deadlock with that writer. The versions stay; their
     * notes go.
     */
    private void assertDepartureWaitsAtTheFirstVersion(Runnable departure) throws Exception {
        var writer = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList(
                        "SELECT id FROM team_item_version WHERE id = ? AND workspace_id = ? FOR UPDATE",
                        first,
                        workspace));
        var departing = CompletableFuture.runAsync(departure, Thread::startVirtualThread);

        writer.commitAfter(departing, () -> {
            assertThat(departing).as("the departure waits for the writer").isNotDone();
            transactions.executeWithoutResult(status -> jdbc.queryForList(
                    "SELECT id FROM team_item_version WHERE id = ? AND workspace_id = ? FOR UPDATE NOWAIT",
                    second,
                    workspace));
        });
        departing.get(20, TimeUnit.SECONDS);

        assertThat(jdbc.queryForList(
                        "SELECT state FROM team_item_version WHERE workspace_id = ?", String.class, workspace))
                .isEqualTo(List.of("AVAILABLE", "AVAILABLE"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_context WHERE workspace_id = ?", Long.class, workspace))
                .isZero();
    }

    private long item() {
        return item(team);
    }

    private long item(UUID owner) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                owner));
    }

    /** A version with a note, written as a submission writes them. */
    private void version(UUID id, long item, int sequence) {
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by,"
                            + " submitted_at, request_key, state, expires_at) VALUES (?, ?, ?, ?, ?, now(),"
                            + " gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')",
                    id,
                    workspace,
                    item,
                    sequence,
                    student);
            jdbc.update(
                    "INSERT INTO team_context(id, workspace_id, version_id, text, shared_with_review)"
                            + " VALUES (gen_random_uuid(), ?, ?, 'Why we chose this', false)",
                    workspace,
                    id);
        });
    }
}
