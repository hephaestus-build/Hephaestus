package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedSnapshots;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The team item of a submitted version, in any state. The rows are written with SQL, because nothing writes them yet. */
class SubmittedVersionsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SubmittedVersions versions;

    @Autowired
    private SubmittedSnapshots snapshots;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldNameTheTeamItemOfEachVersionInAnyStateWhenItIsInTheWorkspace() {
        databaseTestUtils.cleanDatabase();
        var course = data.scenario();
        long student = Objects.requireNonNull(course.account().getId());
        long board = teams.teamItem(course.workspace(), teams.team(course.workspace(), student), "team.board");
        UUID ended = teams.version(course.workspace(), board, student);
        UUID available = teams.version(course.workspace(), board, student);
        jdbc.update(
                "UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ? AND workspace_id = ?",
                ended,
                id(course.workspace()));
        var elsewhere = data.scenario();
        long theirStudent = Objects.requireNonNull(elsewhere.account().getId());
        UUID foreign = teams.version(
                elsewhere.workspace(),
                teams.teamItem(elsewhere.workspace(), teams.team(elsewhere.workspace(), theirStudent), "team.board"),
                theirStudent);

        assertThat(versions.itemsOf(id(course.workspace()), List.of(ended, available, foreign, UUID.randomUUID())))
                .isEqualTo(Map.of(ended, board, available, board));
        assertThat(versions.itemsOf(id(elsewhere.workspace()), List.of(ended))).isEmpty();
        assertThat(versions.itemsOf(id(course.workspace()), List.of())).isEmpty();
    }

    @Test
    void shouldResolveOnlyKnownSnapshotsInTheWorkspace() {
        var course = data.scenario();
        long student = Objects.requireNonNull(course.account().getId());
        long board = teams.teamItem(course.workspace(), teams.team(course.workspace(), student), "team.board");
        var stored = teams.capturedBoard(course.workspace(), board, student);

        var elsewhere = data.scenario();
        long theirStudent = Objects.requireNonNull(elsewhere.account().getId());
        long theirBoard =
                teams.teamItem(elsewhere.workspace(), teams.team(elsewhere.workspace(), theirStudent), "team.board");
        var foreignStored = teams.capturedBoard(elsewhere.workspace(), theirBoard, theirStudent);

        var local = new SubmittedSnapshots.SnapshotRef(stored.versionId(), "board");
        var foreign = new SubmittedSnapshots.SnapshotRef(foreignStored.versionId(), "board");
        var unknown = new SubmittedSnapshots.SnapshotRef(stored.versionId(), "unknown");
        var foreignNotes = new SubmittedSnapshots.SnapshotRef(foreignStored.versionId(), "notes");
        var requested = List.of(local, foreign, unknown, foreignNotes);
        assertThat(snapshots.ids(id(course.workspace()), requested)).isEqualTo(Map.of(local, stored.boardSnapshotId()));
        assertThat(snapshots.ids(id(elsewhere.workspace()), requested))
                .isEqualTo(Map.of(
                        foreign, foreignStored.boardSnapshotId(), foreignNotes, foreignStored.notesSnapshotId()));
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
