package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedSnapshots;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedSnapshots.ElementRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions.Ref;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The title and the number of a submitted version, and the labels of its elements, as the member routes of a team's
 * reviews read them.
 */
class SubmittedVersionReadsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SubmittedVersions versions;

    @Autowired
    private SubmittedSnapshots snapshots;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MembershipService memberships;

    private Workspace course;
    private long board;
    private long student;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "course-" + UUID.randomUUID().toString().substring(0, 8)));
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        board = teams.teamItem(course, teams.team(course, student), "team.board");
    }

    @Test
    void shouldNameTheTitleOfAnAvailableTitledVersionOnlyAndTheNumberOfEveryVersion() {
        var first = new Ref(board, teams.version(course, board, student));
        var second = new Ref(board, teams.version(course, board, student));
        var expired = new Ref(board, teams.version(course, board, student));
        var withdrawn = new Ref(board, teams.version(course, board, student));
        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?",
                expired.versionId());
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", withdrawn.versionId());
        var unknown = new Ref(board, UUID.randomUUID());
        var otherItem = new Ref(board + 1, first.versionId());
        var all = List.of(first, second, expired, withdrawn, unknown, otherItem);

        jdbc.update("UPDATE team_item_version SET title = NULL WHERE id = ?", second.versionId());

        assertThat(versions.titles(id(), all))
                .as("an untitled version has no title")
                .containsOnly(Map.entry(first, "Cup return"));
        assertThat(versions.numbers(id(), all))
                .containsOnly(
                        Map.entry(first, 1), Map.entry(second, 2), Map.entry(expired, 3), Map.entry(withdrawn, 4));
        assertThat(versions.titles(id() + 1, all)).as("another workspace").isEmpty();
        assertThat(versions.numbers(id() + 1, all)).as("another workspace").isEmpty();
        assertThat(versions.titles(id(), List.of())).isEmpty();
    }

    @Test
    void shouldNameNoTitleOnceTheItemIsRemoved() {
        var version = new Ref(board, teams.version(course, board, student));
        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", board);

        assertThat(versions.titles(id(), List.of(version))).isEmpty();
    }

    /**
     * An expiry date passes without a write: the element rows of such a version are still stored, and its labels are
     * absent all the same.
     */
    @Test
    void shouldNameTheLabelOfAnElementOnlyWhileItsVersionIsAvailable() {
        var available = teams.capturedBoard(course, board, student);
        var expired = teams.capturedBoard(course, board, student);
        var withdrawn = teams.capturedBoard(course, board, student);
        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?",
                expired.versionId());
        jdbc.update(
                "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", withdrawn.versionId());
        var sticky = new ElementRef(available.boardSnapshotId(), "sticky");
        var note = new ElementRef(available.notesSnapshotId(), "note");
        var expiredSticky = new ElementRef(expired.boardSnapshotId(), "sticky");
        var all = List.of(
                sticky,
                note,
                expiredSticky,
                new ElementRef(withdrawn.boardSnapshotId(), "sticky"),
                new ElementRef(available.boardSnapshotId(), "note"),
                new ElementRef(available.boardSnapshotId(), "unknown"),
                new ElementRef(UUID.randomUUID(), "sticky"));

        assertThat(snapshots.labels(id(), all))
                .as("only the elements of the available version, each in its own snapshot")
                .containsOnly(Map.entry(sticky, "Cups"), Map.entry(note, "Cups"));
        assertThat(jdbc.queryForObject(
                        "SELECT label FROM team_element WHERE snapshot_id = ? AND element_id = 'sticky'",
                        String.class,
                        expiredSticky.snapshotId()))
                .as("the element of the version past its expiry date is still stored")
                .isEqualTo("Cups");
        assertThat(snapshots.labels(id() + 1, all)).as("another workspace").isEmpty();
        assertThat(snapshots.labels(id(), List.of())).isEmpty();

        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", board);
        assertThat(snapshots.labels(id(), all)).as("the item is removed").isEmpty();
    }

    private long id() {
        return Objects.requireNonNull(course.getId());
    }
}
