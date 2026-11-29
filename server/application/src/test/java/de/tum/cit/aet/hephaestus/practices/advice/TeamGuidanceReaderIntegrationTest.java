package de.tum.cit.aet.hephaestus.practices.advice;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceReads.State;
import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceReads.TeamGuidance;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Which member reads which TEAM guidance revision (TEAM-GUIDANCE § 7). A and B joined before the first version's review
 * was sealed; C joined after it. The guidance is written with SQL, because nothing writes it yet.
 */
class TeamGuidanceReaderIntegrationTest extends BaseIntegrationTest {

    private static final Instant NOW = Instant.now();
    private static final Instant BEFORE = NOW.minus(Duration.ofHours(3));
    private static final Instant SEALED = NOW.minus(Duration.ofHours(2));
    private static final Instant JOINED = NOW.minus(Duration.ofHours(1));

    @Autowired
    private TeamGuidanceReads reads;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private JdbcTemplate jdbc;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long practice;
    private long a;
    private long c;
    private UUID team;
    private long board;
    private long item;
    private UUID advice;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        practice = Objects.requireNonNull(scenario.practice().getId());
        a = account();
        long b = account();
        c = account();
        team = teams.team(course);
        teams.join(course, team, a, BEFORE);
        teams.join(course, team, b, BEFORE);
        teams.join(course, team, c, JOINED);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        advice = teams.advice(course, team, practice);
    }

    @Test
    void shouldGiveTheTextToAnEarlierMemberAndHideItFromOneWhoJoinedLater() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);

        assertThat(reads.revision(id(course), team, revision, a))
                .satisfies(read -> assertThat(read.state()).isEqualTo(State.READABLE))
                .satisfies(read -> assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE));
        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
        assertThat(reads.current(id(course), team, practice, c))
                .hasValueSatisfying(read -> assertHidden(read, State.UNAVAILABLE));
    }

    @Test
    void shouldHideFromALaterMemberARevisionWrittenAfterTheJoinThatRestsOnAnEarlierReview() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), NOW);

        assertThat(reads.revision(id(course), team, revision, a).state()).isEqualTo(State.READABLE);
        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
    }

    @Test
    void shouldGiveALaterMemberARevisionThatRestsOnlyOnReviewsSealedAfterTheJoin() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), NOW), NOW);

        assertThat(reads.revision(id(course), team, revision, c))
                .satisfies(read -> assertThat(read.state()).isEqualTo(State.READABLE))
                .satisfies(read -> assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE));
    }

    @Test
    void shouldCountTheLatestJoinAfterAMemberLeftAndRejoined() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), NOW), NOW);
        assertThat(reads.revision(id(course), team, revision, c).state()).isEqualTo(State.READABLE);

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, c);
        teams.join(course, team, c, NOW.plus(Duration.ofMinutes(1)));

        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
    }

    @Test
    void shouldReadAsStaleWhenAVersionPassedItsExpiryOrAnObservationWent() {
        UUID expiring = teams.version(course, board, a);
        UUID expired = guidance(sealedResult(expiring, SEALED), SEALED);
        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?", expiring);
        UUID observation = sealedResult(teams.version(course, board, a), SEALED);
        UUID lost = guidance(observation, SEALED);
        jdbc.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", observation, id(course));

        UUID unsourced = teams.revision(course, team, advice, SEALED);

        assertHidden(reads.revision(id(course), team, unsourced, a), State.STALE);
        assertHidden(reads.revision(id(course), team, expired, a), State.STALE);
        assertHidden(reads.revision(id(course), team, lost, a), State.STALE);
        assertHidden(reads.revision(id(course), team, expired, c), State.STALE);
    }

    @Test
    void shouldFindNothingForANonMemberOrAnotherTeamsRevision() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);
        long outsider = account();
        UUID otherTeam = teams.team(course);
        teams.join(course, otherTeam, outsider, BEFORE);

        assertThat(reads.current(id(course), team, practice, outsider)).isEmpty();
        assertHidden(reads.revision(id(course), team, revision, outsider), State.MISSING);
        assertHidden(reads.revision(id(course), otherTeam, revision, outsider), State.MISSING);
    }

    @Test
    void shouldReadARetiredEntryAndAnOlderRevisionAsSuch() {
        UUID older = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);
        UUID newer = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);

        assertHidden(reads.revision(id(course), team, older, a), State.SUPERSEDED);
        assertThat(reads.current(id(course), team, practice, a))
                .hasValueSatisfying(read -> assertThat(read.revisionId()).isEqualTo(newer));

        jdbc.update(
                "UPDATE team_advice SET state = 'RETIRED', retire_reason = 'RESOLVED', retired_at = now(),"
                        + " version = version + 1 WHERE id = ?",
                advice);
        assertHidden(reads.revision(id(course), team, newer, a), State.RETIRED);
    }

    @Test
    void shouldGiveTheTeamOnlyGuidanceWrittenAndSealedAfterItsLatestJoin() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), NOW), NOW);

        assertThat(reads.currentForTeam(id(course), team, JOINED))
                .singleElement()
                .satisfies(read -> {
                    assertThat(read.revisionId()).isEqualTo(revision);
                    assertThat(read.practiceId()).isEqualTo(practice);
                    assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE);
                    assertThat(read.earliestSeal()).isAfterOrEqualTo(JOINED);
                    assertThat(read.writtenAt()).isAfterOrEqualTo(JOINED);
                });
    }

    @Test
    void shouldReturnTheEarliestSealOfTheReviewsTheTeamGuidanceRestsOn() {
        Instant earlier = NOW.minus(Duration.ofMinutes(30));
        UUID first = sealedResult(teams.version(course, board, a), earlier);
        UUID second = sealedResult(teams.version(course, board, a), NOW);
        UUID revision = guidance(first, NOW);
        teams.source(course, team, revision, second, null, observedVersion(second));

        assertThat(reads.currentForTeam(id(course), team, JOINED))
                .singleElement()
                .satisfies(read -> assertThat(read.earliestSeal()).isBefore(NOW.minus(Duration.ofMinutes(29))));
    }

    @Test
    void shouldKeepFromTheTeamGuidanceThatRestsOnAnEarlierReviewOrWasWrittenBeforeTheJoin() {
        guidance(sealedResult(teams.version(course, board, a), SEALED), NOW);
        assertThat(reads.currentForTeam(id(course), team, JOINED)).isEmpty();

        guidance(sealedResult(teams.version(course, board, a), NOW), SEALED);
        assertThat(reads.currentForTeam(id(course), team, JOINED)).isEmpty();
    }

    @Test
    void shouldReadARevisionWhoseTwoSourcesCiteOneObservation() {
        UUID observation = teams.resultWithProblem(
                scenario,
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                item,
                teams.version(course, board, a).toString(),
                null,
                NOW);
        teams.link(course, observation, team);
        UUID version = observedVersion(observation);
        UUID revision = teams.revision(course, team, advice, NOW);
        teams.source(course, team, revision, observation, null, version);
        teams.source(course, team, revision, observation, teams.problemOf(observation), version);

        assertThat(reads.revision(id(course), team, revision, c))
                .satisfies(read -> assertThat(read.state()).isEqualTo(State.READABLE))
                .satisfies(read -> assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE));
        assertThat(reads.currentForTeam(id(course), team, JOINED))
                .singleElement()
                .satisfies(read -> assertThat(read.revisionId()).isEqualTo(revision));
    }

    @Test
    void shouldHideFromALaterMemberARevisionThatAlsoRestsOnAReviewSealedBeforeTheJoin() {
        UUID earlier = sealedResult(teams.version(course, board, a), SEALED);
        UUID later = sealedResult(teams.version(course, board, a), NOW);
        UUID revision = guidance(later, NOW);
        teams.source(course, team, revision, earlier, null, observedVersion(earlier));

        assertThat(reads.revision(id(course), team, revision, a).state()).isEqualTo(State.READABLE);
        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
        assertThat(reads.currentForTeam(id(course), team, JOINED)).isEmpty();
    }

    @Test
    void shouldHideFromALaterMemberARevisionWrittenBeforeTheJoinOnAReviewSealedAfterIt() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), NOW), SEALED);

        assertThat(reads.revision(id(course), team, revision, a).state()).isEqualTo(State.READABLE);
        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
    }

    @Test
    void shouldLeaveAStaleRevisionOutOfTheTeamRead() {
        UUID expiring = teams.version(course, board, a);
        guidance(sealedResult(expiring, NOW), NOW);
        assertThat(reads.currentForTeam(id(course), team, JOINED)).hasSize(1);

        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?", expiring);

        assertThat(reads.currentForTeam(id(course), team, JOINED)).isEmpty();
    }

    @Test
    void shouldLeaveARetiredEntryOutOfTheTeamRead() {
        guidance(sealedResult(teams.version(course, board, a), NOW), NOW);
        assertThat(reads.currentForTeam(id(course), team, JOINED)).hasSize(1);

        jdbc.update(
                "UPDATE team_advice SET state = 'RETIRED', retire_reason = 'RESOLVED', retired_at = now(),"
                        + " version = version + 1 WHERE id = ?",
                advice);

        assertThat(reads.currentForTeam(id(course), team, JOINED)).isEmpty();
    }

    @Test
    void shouldFindNothingThroughAnotherWorkspace() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);
        long other = id(data.inAnotherWorkspace(scenario).workspace());

        assertHidden(reads.revision(other, team, revision, a), State.MISSING);
        assertThat(reads.current(other, team, practice, a)).isEmpty();
        assertThat(reads.currentForTeam(other, team, BEFORE)).isEmpty();
    }

    /** A team review's observation of {@code version}, sealed at {@code sealedAt}, linked to the team. */
    private UUID sealedResult(UUID version, Instant sealedAt) {
        UUID result =
                teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, sealedAt);
        teams.link(course, result, team);
        return result;
    }

    /** A revision written at {@code writtenAt} whose one source is {@code result}. */
    private UUID guidance(UUID result, Instant writtenAt) {
        UUID version = observedVersion(result);
        UUID revision = teams.revision(course, team, advice, writtenAt);
        teams.source(course, team, revision, result, null, version);
        return revision;
    }

    /** The version that a result observed. */
    private UUID observedVersion(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT CAST(item_version AS uuid) FROM result WHERE id = ?", UUID.class, result));
    }

    private static void assertHidden(TeamGuidance read, State state) {
        assertThat(read.state()).isEqualTo(state);
        assertThat(read.text()).isNull();
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private long account() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, id, WorkspaceRole.MEMBER);
        return id;
    }
}
