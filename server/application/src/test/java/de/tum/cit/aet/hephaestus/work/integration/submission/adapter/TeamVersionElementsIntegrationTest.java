package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements.ElementSpan;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamVersionElements.SnapshotRef;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The stored elements of a pinned team version, read for a review only within its workspace, item, kind and version.
 */
class TeamVersionElementsIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("team.board");

    private static final String VERSION_1 = """
            {"normalizer":"figma-selection/1","elements":[\
            {"id":"10:1","kind":"section","parent":null,"name":"Refill journey"},\
            {"id":"1:1","kind":"sticky","parent":null,"text":"Return the cup at any counter"}],"limitations":[]}""";

    @Autowired
    private TeamVersionElements elements;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private Workspace course;
    private long student;
    private UUID team;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace();
        student = member(course);
        team = team(course, student);
    }

    @Test
    void shouldReadEveryElementOfThePinnedVersionWhenItIsAvailable() {
        var submitted = submit();

        var read = elements.elements(id(course), submitted.itemId(), BOARD, submitted.versionId());

        var stored = jdbc.query(
                "SELECT s.role, s.snapshot_key, e.element_id, e.kind, e.label, e.first_line, e.last_line"
                        + " FROM team_element e JOIN team_snapshot s ON s.id = e.snapshot_id WHERE s.version_id = ?",
                (row, n) -> tuple(
                        new SnapshotRef(row.getString(1), row.getString(2)),
                        row.getString(3),
                        row.getString(4),
                        row.getString(5),
                        row.getInt(6),
                        row.getInt(7)),
                submitted.versionId());
        assertThat(read)
                .extracting(
                        ElementSpan::snapshot,
                        ElementSpan::elementId,
                        ElementSpan::kind,
                        ElementSpan::label,
                        ElementSpan::firstLine,
                        ElementSpan::lastLine)
                .containsExactlyInAnyOrderElementsOf(stored);
        assertThat(read).extracting(ElementSpan::elementId).contains("10:1", "1:1");
        assertThat(read).extracting(span -> span.snapshot().role()).containsOnly("MAIN");
    }

    @Test
    void shouldReadNothingWhenTheVersionIsMissing() {
        var submitted = submit();

        assertThat(elements.elements(id(course), submitted.itemId(), BOARD, UUID.randomUUID()))
                .isEmpty();
    }

    @Test
    void shouldReadNothingWhenTheWorkspaceIsAnother() {
        var submitted = submit();
        var other = workspace();

        assertThat(elements.elements(id(other), submitted.itemId(), BOARD, submitted.versionId()))
                .isEmpty();
    }

    @Test
    void shouldReadNothingWhenTheItemOrTheKindIsAnother() {
        var submitted = submit();
        var otherItem = submit();

        assertThat(elements.elements(id(course), otherItem.itemId(), BOARD, submitted.versionId()))
                .isEmpty();
        assertThat(elements.elements(id(course), submitted.itemId(), new ItemKind("team.other"), submitted.versionId()))
                .isEmpty();
    }

    @Test
    void shouldReadNothingWhenTheVersionEnded() {
        var submitted = submit();
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", submitted.versionId());

        assertThat(elements.elements(id(course), submitted.itemId(), BOARD, submitted.versionId()))
                .isEmpty();
    }

    @Test
    void shouldNameTheSnapshotOfACitedPathOnlyThroughItsOwnSource() {
        String elementsSource = TeamItemSource.ELEMENTS.value();
        String supportingSource = TeamItemSource.SUPPORTING.value();

        assertThat(elements.snapshot(elementsSource, "context/snapshot/board.txt"))
                .contains(new SnapshotRef("MAIN", "board"));
        assertThat(elements.snapshot(supportingSource, "context/supporting/notes.txt"))
                .contains(new SnapshotRef("SUPPORTING", "notes"));
        assertThat(elements.snapshot(elementsSource, "context/supporting/notes.txt"))
                .isEqualTo(Optional.empty());
        assertThat(elements.snapshot(supportingSource, "context/snapshot/board.txt"))
                .isEqualTo(Optional.empty());
        assertThat(elements.snapshot(elementsSource, "context/snapshot/board.json"))
                .isEqualTo(Optional.empty());
        assertThat(elements.snapshot("item.diff", "context/snapshot/board.txt")).isEqualTo(Optional.empty());
    }

    private Submitted submit() {
        return submissions.submit(
                new Sender(id(course), team, student),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        null,
                        BOARD,
                        "figma-selection/1",
                        VERSION_1.getBytes(StandardCharsets.UTF_8),
                        "Cup return",
                        null,
                        null),
                UUID.randomUUID());
    }

    private Workspace workspace() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "elements-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        return account;
    }

    private UUID team(Workspace workspace, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(workspace),
                id,
                account);
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
