package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The erasure of a person's part in a project team waits for a workspace purge at the workspace row, before it holds any
 * row of the workspace, however long the purge runs. The rows are written with SQL, because nothing writes them yet.
 */
class TeamErasureLockIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private long workspace;
    private long student;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        Workspace course = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "course-" + UUID.randomUUID().toString().substring(0, 8)));
        workspace = Objects.requireNonNull(course.getId());
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        UUID team = UUID.randomUUID();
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
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                team));
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (gen_random_uuid(), ?, ?, 1, ?, now(),"
                        + " gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')",
                workspace,
                item,
                student);
    }

    @ParameterizedTest
    @ValueSource(strings = {"team_item_version", "project_team_member", "membership"})
    void shouldWaitForTheWorkspaceRowHoweverLongItIsHeld(String name) throws Exception {
        PersonDataContributor store = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(contributor -> contributor.store().equals(name))
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(student, List.of(), List.of());
        var purge = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM workspace WHERE id = ? FOR UPDATE", workspace));
        var erasing = CompletableFuture.supplyAsync(() -> transactions.execute(status -> {
            // A bound far below the wait, so only a step that lifts it for this wait completes.
            jdbc.execute("SET LOCAL lock_timeout = '200ms'");
            return store.erase(store.select(person), person);
        }));

        purge.commitAfter(
                erasing,
                () -> Awaitility.await()
                        .during(Duration.ofSeconds(1))
                        .atMost(Duration.ofSeconds(5))
                        .until(() -> !erasing.isDone()));

        assertThat(erasing.get(20, TimeUnit.SECONDS)).isEqualTo(1L);
    }
}
