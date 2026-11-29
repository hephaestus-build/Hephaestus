package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceCeiling;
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
 * Who reads the content of a team review, by its seals (ADR 0167 decision 3). A and B joined before the review of
 * version 1 sealed, and C joined later. The rows are written with SQL, because nothing writes team reviews yet.
 */
class ContentAudienceCeilingIntegrationTest extends BaseIntegrationTest {
    private static final Instant JOINED = Instant.parse("2026-10-01T08:00:00Z");
    private static final Instant SEALED = JOINED.plus(Duration.ofDays(2));
    private static final Instant LATER_JOIN = SEALED.plus(Duration.ofDays(2));
    private static final Instant CLOSED = LATER_JOIN.plus(Duration.ofDays(2));
    private static final Instant SECOND_SEAL = CLOSED.plus(Duration.ofDays(2));

    @Autowired
    private ContentAudienceCeiling ceiling;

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
    void shouldHideAReviewAndItsObservationsFromAMemberWhoJoinedAfterItSealed() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        assertThat(ceiling.mayReadReview(id(), review, a)).isTrue();
        assertThat(ceiling.readableObservations(id(), Set.of(observation), a)).containsExactly(observation);
        assertThat(ceiling.mayReadReview(id(), review, c)).isFalse();
        assertThat(ceiling.readableObservations(id(), Set.of(observation), c)).isEmpty();
    }

    @Test
    void shouldReadTheSealAndNotTheCloseForAMemberWhoJoinedBetweenThem() {
        UUID review = reviewOf(observation(SEALED, null));
        seal(review, SEALED, CLOSED);

        assertThat(LATER_JOIN).isBetween(SEALED, CLOSED);
        assertThat(ceiling.mayReadReview(id(), review, c)).isFalse();
    }

    @Test
    void shouldKeepTheReviewsCeilingWhenItsResultsArePurged() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);

        jdbc.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", observation, id());

        assertThat(ceiling.mayReadReview(id(), review, c)).isFalse();
        assertThat(ceiling.mayReadReview(id(), review, a)).isTrue();
        assertThat(ceiling.readableObservations(id(), Set.of(observation), a)).isEmpty();
    }

    @Test
    void shouldReadTheCloseOfAReviewWithNoSealAndTheReadTimeOfAnOpenOne() {
        UUID closedEarly = reviewOf(observation(SEALED, null));
        seal(closedEarly, null, SEALED);
        UUID closedLate = reviewOf(observation(SEALED, null));
        seal(closedLate, null, CLOSED);
        // A review that is still queued, with no result: a terminal review keeps its status.
        UUID open = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', CAST(? AS text), 'status', 'QUEUED', 'completed_at', NULL, 'stop_reason', NULL,
                  'sealed_at', NULL))).*
                FROM review v WHERE v.id = ?
                """, open.toString(), closedLate);

        assertThat(ceiling.mayReadReview(id(), closedEarly, c)).isFalse();
        assertThat(ceiling.mayReadReview(id(), closedLate, c)).isTrue();
        assertThat(ceiling.mayReadReview(id(), open, c))
                .as("an open review with no seal")
                .isTrue();
        assertThat(ceiling.mayReadReview(id(), open, account()))
                .as("a workspace member outside the team")
                .isFalse();
    }

    @Test
    void shouldReadEachObservationThatAGuidanceRevisionRestsOnByItsOwnSeal() {
        // Version 1 sealed before C joined, version 2 after. A revision written after C's join rests on both, as one
        // that reuses version 1's observation inside version 2 does: C reads only version 2's, so not the revision.
        UUID first = observation(SEALED, null);
        seal(reviewOf(first), SEALED, CLOSED);
        UUID second = observation(SECOND_SEAL, null);
        UUID secondReview = reviewOf(second);
        seal(secondReview, SECOND_SEAL, SECOND_SEAL);
        var restsOn = List.of(first, second);

        assertThat(ceiling.readableObservations(id(), restsOn, c)).containsExactly(second);
        assertThat(ceiling.readableObservations(id(), restsOn, a)).containsExactlyInAnyOrderElementsOf(restsOn);
        assertThat(ceiling.mayReadReview(id(), secondReview, c)).isTrue();
    }

    @Test
    void shouldAnswerEveryOtherReaderAndReviewAsNotReadable() {
        UUID observation = observation(SEALED, null);
        UUID review = reviewOf(observation);
        seal(review, SEALED, CLOSED);
        long admin = account(WorkspaceRole.ADMIN);
        UUID personal = teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), a);
        var otherScenario = data.scenario();
        long otherWorkspace = Objects.requireNonNull(otherScenario.workspace().getId());

        assertThat(ceiling.mayReadReview(id(), review, admin))
                .as("a workspace admin outside the team")
                .isFalse();
        assertThat(ceiling.mayReadReview(id(), UUID.randomUUID(), a))
                .as("an unknown review")
                .isFalse();
        assertThat(ceiling.mayReadReview(otherWorkspace, review, a))
                .as("asked in another workspace")
                .isFalse();
        assertThat(ceiling.mayReadReview(id(), reviewOf(personal), a))
                .as("a personal review")
                .isFalse();
        assertThat(ceiling.readableObservations(id(), Set.of(personal, UUID.randomUUID()), a))
                .isEmpty();
        assertThat(ceiling.readableObservations(otherWorkspace, Set.of(observation), a))
                .isEmpty();

        // A removed member reads nothing, and a rejoin is a join after the seal.
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, b);
        assertThat(ceiling.mayReadReview(id(), review, b)).isFalse();
        join(b, LATER_JOIN);
        assertThat(ceiling.mayReadReview(id(), review, b)).as("a rejoin").isFalse();
        assertThat(ceiling.readableObservations(id(), Set.of(observation), b)).isEmpty();

        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);
        assertThat(ceiling.mayReadReview(id(), review, a)).as("a removed team").isFalse();
    }

    @Test
    void shouldExportWhatATeamReviewAddressedToThePersonFromEveryMembershipAndNothingElse() {
        UUID addressed = observation(SEALED, c);
        UUID teamWide = observation(SEALED, null);
        UUID aboutA = observation(SEALED, a);
        UUID personal = teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), c);
        var all = List.of(addressed, teamWide, aboutA, personal);
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, c);

        assertThat(ceiling.readableObservations(id(), all, c)).isEmpty();
        assertThat(ceiling.addressedInOwnExport(id(), all, c)).containsExactly(addressed);
        assertThat(ceiling.addressedInOwnExport(id(), all, a)).containsExactly(aboutA);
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
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, id, role);
        return id;
    }

    private long id() {
        return Objects.requireNonNull(course.getId());
    }
}
