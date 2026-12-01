package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions.Ref;
import de.tum.cit.aet.hephaestus.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The title and the number of a submitted version, as the member routes of a team's reviews read them. */
class SubmittedVersionReadsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SubmittedVersions versions;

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

    private long id() {
        return Objects.requireNonNull(course.getId());
    }
}
