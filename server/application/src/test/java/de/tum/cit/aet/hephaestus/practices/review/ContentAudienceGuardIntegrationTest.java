package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Who reads the content of a team review (ADR 0167 decision 3): every current member of its team, with the team's
 * whole history. Each case asks the team form, the review form and the observation form
 * of one rule. A and B joined before the review of version 1 sealed, and C joined later. The rows are written with SQL,
 * because nothing writes team reviews yet.
 */
class ContentAudienceGuardIntegrationTest extends BaseIntegrationTest {
    private static final Instant JOINED = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant SEALED = JOINED.plus(Duration.ofDays(2));
    private static final Instant LATER_JOIN = SEALED.plus(Duration.ofDays(2));
    private static final Instant CLOSED = LATER_JOIN.plus(Duration.ofDays(2));
    private static final Instant SECOND_SEAL = CLOSED.plus(Duration.ofDays(2));

    @Autowired
    private ContentAudienceGuard guard;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long a;
    private long b;
    private long c;
    private UUID team;
    private long item;
    private UUID version;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        teams.teamMentoring(course, true);
        a = account();
        b = account();
        c = account();
        team = teams.team(course);
        join(a, JOINED);
        join(b, JOINED);
        join(c, LATER_JOIN);
        long board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        version = teams.version(course, board, a);
    }

    @Test
    void shouldShowAReviewAndItsObservationsToAMemberWhoJoinedBeforeOrAfterItSealed() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        assertReadable(a, review, observation);
        assertReadable(c, review, observation);
    }

    @Test
    void shouldShowAReviewWithNoSealOrNoCloseToAMemberWhoJoinedLater() {
        UUID closed = reviewOf(observation(SEALED, null));
        seal(closed, null, SEALED);
        // A review that is still queued, with no result: a terminal review keeps its status.
        UUID open = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
              'id', CAST(? AS text), 'status', 'QUEUED', 'completed_at', NULL, 'stop_reason', NULL,
              'sealed_at', NULL))).*
            FROM review v WHERE v.id = ?
            """, open.toString(), closed);

        assertThat(guard.mayReadReview(id(), closed, c))
                .as("a review closed with no seal")
                .isTrue();
        assertThat(guard.mayReadReview(id(), open, c)).as("an open review").isTrue();
        assertThat(guard.mayReadReview(id(), open, account()))
                .as("a workspace member outside the team")
                .isFalse();
    }

    @Test
    void shouldKeepTheReviewReadableWhenItsResultsArePurged() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        jdbc.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", observation, id());

        assertThat(guard.mayReadReview(id(), review, c)).isTrue();
        assertThat(guard.readableObservations(id(), Set.of(observation), c)).isEmpty();
    }

    @Test
    void shouldShowEveryObservationThatAGuidanceRevisionRestsOnToAMemberWhoJoinedBetweenThem() {
        UUID first = observation(SEALED, null);
        seal(reviewOf(first), SEALED, CLOSED);
        UUID second = observation(SECOND_SEAL, null);
        seal(reviewOf(second), SECOND_SEAL, SECOND_SEAL);
        var restsOn = List.of(first, second);

        assertThat(guard.readableObservations(id(), restsOn, c)).containsExactlyInAnyOrderElementsOf(restsOn);
        assertThat(guard.readableObservations(id(), restsOn, account()))
                .as("a workspace member outside the team")
                .isEmpty();
    }

    @Test
    void shouldRefuseWorkspaceOwnersAndAdminsOutsideTheTeam() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        assertNotReadable(account(WorkspaceRole.OWNER), review, observation);
        assertNotReadable(account(WorkspaceRole.ADMIN), review, observation);
    }

    @Test
    void shouldLetAnAdministratorReadAsACurrentTeamMember() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long admin = account(WorkspaceRole.ADMIN);
        join(admin, JOINED);

        assertReadable(admin, review, observation);
    }

    @Test
    void shouldLetCurrentMembersReadATeamWithNoReviews() {
        UUID empty = teams.team(course);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(),
                empty,
                a);

        assertThat(guard.mayReadTeam(id(), empty, a)).as("a member").isTrue();
        assertThat(guard.mayReadTeam(id(), empty, account(WorkspaceRole.ADMIN)))
                .as("an admin outside the team")
                .isFalse();
        assertThat(guard.mayReadTeam(id(), empty, b))
                .as("a member of another team")
                .isFalse();
        assertThat(guard.mayReadTeam(id(), empty, account()))
                .as("a workspace member")
                .isFalse();
    }

    /** One call answers for every team of which the reader is a current member. */
    @Test
    void shouldNameTheTeamsThatEachReaderMayReadInOneCall() {
        teams.team(course);
        UUID removed = teams.team(course);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);

        long admin = account(WorkspaceRole.ADMIN);
        assertThat(guard.readableTeams(id(), admin)).isEmpty();
        join(admin, JOINED);
        assertThat(guard.readableTeams(id(), admin)).containsExactly(team);
        assertThat(guard.readableTeams(id(), a)).containsExactly(team);
        assertThat(guard.readableTeams(id(), account())).isEmpty();
        assertThat(guard.readableTeams(id() + 1, account(WorkspaceRole.OWNER)))
                .as("another workspace's teams")
                .isEmpty();
    }

    @Test
    void shouldRefuseAWorkspaceMemberOutsideTheTeam() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        assertNotReadable(account(), review, observation);
    }

    @Test
    void shouldRefuseStaffWhoseAccountIsNotActive() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long blocked = account(WorkspaceRole.ADMIN, Account.Status.BLOCKED);

        assertNotReadable(blocked, review, observation);
    }

    @Test
    void shouldRefuseATeamMemberWhoseAccountIsBlocked() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long member = account();
        join(member, JOINED);
        assertReadable(member, review, observation);

        var blocked = accounts.findById(member).orElseThrow();
        AccountFixtures.moveTo(blocked, Account.Status.BLOCKED);
        accounts.save(blocked);

        assertNotReadable(member, review, observation);
    }

    @Test
    void shouldRefuseStaffWhoLeftTheWorkspace() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long admin = account(WorkspaceRole.ADMIN);
        join(admin, JOINED);
        assertReadable(admin, review, observation);

        memberships.leave(id(), admin);

        assertNotReadable(admin, review, observation);
    }

    @Test
    void shouldRefuseARemovedMemberAndGiveTheWholeHistoryBackOnARejoin() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, b);
        assertNotReadable(b, review, observation);

        join(b, LATER_JOIN);
        assertReadable(b, review, observation);
    }

    @Test
    void shouldRefuseMembersAndStaffForARemovedTeam() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long admin = account(WorkspaceRole.ADMIN);
        join(admin, JOINED);

        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);

        assertNotReadable(a, review, observation);
        assertNotReadable(admin, review, observation);
    }

    @Test
    void shouldRefuseAnUnknownIdAPersonalReviewAndAReadThroughAnotherWorkspace() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long admin = account(WorkspaceRole.ADMIN);
        UUID personal = teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), a);
        var otherScenario = data.scenario();
        teams.teamMentoring(otherScenario.workspace(), true);
        long otherWorkspace = Objects.requireNonNull(otherScenario.workspace().getId());
        long otherAdmin =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Tutor", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(otherScenario.workspace(), otherAdmin, WorkspaceRole.ADMIN);

        for (long reader : List.of(a, admin)) {
            assertThat(guard.mayReadTeam(id(), UUID.randomUUID(), reader))
                    .as("an unknown team")
                    .isFalse();
            assertThat(guard.mayReadReview(id(), UUID.randomUUID(), reader))
                    .as("an unknown review")
                    .isFalse();
            assertThat(guard.mayReadReview(id(), reviewOf(personal), reader))
                    .as("a personal review")
                    .isFalse();
            assertThat(guard.readableObservations(id(), Set.of(personal, UUID.randomUUID()), reader))
                    .isEmpty();
        }
        for (long reader : List.of(a, admin, otherAdmin)) {
            assertThat(guard.mayReadTeam(otherWorkspace, team, reader))
                    .as("asked in another workspace")
                    .isFalse();
            assertThat(guard.mayReadReview(otherWorkspace, review, reader))
                    .as("asked in another workspace")
                    .isFalse();
            assertThat(guard.readableObservations(otherWorkspace, Set.of(observation), reader))
                    .isEmpty();
            assertThat(guard.readableTeams(otherWorkspace, reader))
                    .as("asked in another workspace")
                    .doesNotContain(team);
        }
    }

    @Test
    void shouldExportWhatATeamReviewAddressedToThePersonFromEveryMembershipAndNothingElse() {
        UUID addressed = observation(SEALED, c);
        UUID teamWide = observation(SEALED, null);
        UUID aboutA = observation(SEALED, a);
        UUID personal = teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), c);
        var all = List.of(addressed, teamWide, aboutA, personal);
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, c);

        assertThat(guard.readableObservations(id(), all, c)).isEmpty();
        assertThat(guard.addressedInOwnExport(id(), all, c)).containsExactly(addressed);
        assertThat(guard.addressedInOwnExport(id(), all, a)).containsExactly(aboutA);
    }

    /**
     * Team mentoring off: no member reads the team, its reviews or its observations. Nothing is gone, so turned on
     * again every read answers as before.
     */
    @Test
    void shouldReadNothingWhileTeamMentoringIsOffAndEverythingOnceItIsBackOn() {
        UUID observation = observation(SEALED, a);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        assertReadable(a, review, observation);

        teams.teamMentoring(course, false);

        assertNotReadable(a, review, observation);
        assertNotReadable(c, review, observation);
        assertThat(guard.readableTeams(id(), a)).isEmpty();

        teams.teamMentoring(course, true);

        assertReadable(a, review, observation);
        assertReadable(c, review, observation);
    }

    /** A member's control over their own words holds while team mentoring is off; the review's audience stays as is. */
    @Test
    void shouldKeepTheAudienceForOwnWordsWhileTeamMentoringIsOff() {
        UUID review = reviewOf(observation(SEALED, null));
        seal(review, SEALED, CLOSED);
        UUID personal =
                reviewOf(teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), a));

        teams.teamMentoring(course, false);

        assertThat(guard.mayReadReview(id(), review, a)).as("a read").isFalse();
        assertThat(guard.inAudienceForOwnWords(id(), review, a))
                .as("a current member")
                .isTrue();
        assertThat(guard.inAudienceForOwnWords(id(), review, account()))
                .as("a workspace member outside the team")
                .isFalse();
        assertThat(guard.inAudienceForOwnWords(id(), personal, a))
                .as("a personal review")
                .isFalse();
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, a);
        assertThat(guard.inAudienceForOwnWords(id(), review, a))
                .as("a removed member")
                .isFalse();
    }

    /** The person's own export holds what a team review addressed to them while team mentoring is off. */
    @Test
    void shouldExportWhatATeamReviewAddressedToThePersonWhileTeamMentoringIsOff() {
        UUID addressed = observation(SEALED, c);
        UUID aboutA = observation(SEALED, a);
        var all = List.of(addressed, aboutA, observation(SEALED, null));

        teams.teamMentoring(course, false);

        assertThat(guard.readableObservations(id(), all, c)).isEmpty();
        assertThat(guard.addressedInOwnExport(id(), all, c)).containsExactly(addressed);
        assertThat(guard.addressedInOwnExport(id(), all, a)).containsExactly(aboutA);
    }

    private void assertReadable(long reader, UUID review, UUID observation) {
        assertThat(guard.mayReadTeam(id(), team, reader)).as("the team").isTrue();
        assertThat(guard.readableTeams(id(), reader)).as("the readable teams").contains(team);
        assertThat(guard.mayReadReview(id(), review, reader)).as("the review").isTrue();
        assertThat(guard.readableObservations(id(), Set.of(observation), reader))
                .as("the observation")
                .containsExactly(observation);
    }

    private void assertNotReadable(long reader, UUID review, UUID observation) {
        assertThat(guard.mayReadTeam(id(), team, reader)).as("the team").isFalse();
        assertThat(guard.readableTeams(id(), reader)).as("the readable teams").doesNotContain(team);
        assertThat(guard.mayReadReview(id(), review, reader)).as("the review").isFalse();
        assertThat(guard.readableObservations(id(), Set.of(observation), reader))
                .as("the observation")
                .isEmpty();
    }

    /** An observation of a team review of its own, about {@code person} or the whole team, sealed at {@code at}. */
    private UUID observation(Instant at, @Nullable Long person) {
        return teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), person, at);
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    private void seal(UUID review, @Nullable Instant sealedAt, Instant completedAt) {
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ? WHERE id = ?",
                sealedAt == null ? null : Timestamp.from(sealedAt),
                Timestamp.from(completedAt),
                review);
    }

    private void join(long account, Instant at) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                id(),
                team,
                account,
                Timestamp.from(at));
    }

    private long account() {
        return account(WorkspaceRole.MEMBER);
    }

    private long account(WorkspaceRole role) {
        return account(role, Account.Status.ACTIVE);
    }

    private long account(WorkspaceRole role, Account.Status status) {
        long id = Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
        memberships.createMembership(course, id, role);
        return id;
    }

    private long id() {
        return Objects.requireNonNull(course.getId());
    }
}
