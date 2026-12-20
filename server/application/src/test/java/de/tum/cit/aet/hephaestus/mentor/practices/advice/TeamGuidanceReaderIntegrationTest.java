package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceReads.State;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceReads.TeamGuidance;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceReads.TeamGuidanceSince;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Which member reads which TEAM guidance revision (TEAM-GUIDANCE § 7). Every current member reads the team's whole
 * history. A and B joined before the first version's review was sealed; C joined after it. The guidance is written with
 * SQL, because nothing writes it yet.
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
    private PracticeVersionService practices;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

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
        teams.teamMentoring(course, true);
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
    void shouldGiveTheTextToAnEarlierMemberAndToOneWhoJoinedLater() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);

        assertReadable(reads.revision(id(course), team, revision, a));
        assertReadable(reads.revision(id(course), team, revision, c));
        assertThat(reads.current(id(course), team, practice, c)).hasValueSatisfying(this::assertReadable);
    }

    @Test
    void shouldGiveALaterMemberARevisionWrittenAfterTheJoinThatRestsOnAnEarlierReview() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), NOW);

        assertReadable(reads.revision(id(course), team, revision, c));
    }

    @Test
    void shouldGiveALaterMemberARevisionThatRestsOnlyOnReviewsSealedAfterTheJoin() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), NOW), NOW);

        assertReadable(reads.revision(id(course), team, revision, c));
    }

    @Test
    void shouldFindNothingForARemovedMemberAndTheWholeHistoryAfterARejoin() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, c);
        assertHidden(reads.revision(id(course), team, revision, c), State.MISSING);
        assertThat(reads.current(id(course), team, practice, c)).isEmpty();

        teams.join(course, team, c, NOW.plus(Duration.ofMinutes(1)));
        assertReadable(reads.revision(id(course), team, revision, c));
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
    void shouldWithholdGuidanceWhileABasisSubmitterIsRestricted() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), NOW);
        assertReadable(reads.revision(id(course), team, revision, c));
        long staff = account(WorkspaceRole.ADMIN);
        assertHidden(reads.revision(id(course), team, revision, staff), State.MISSING);

        UUID restriction = restrict(a);

        assertHidden(reads.revision(id(course), team, revision, staff), State.MISSING);
        assertThat(reads.current(id(course), team, practice, staff)).isEmpty();

        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
        assertThat(reads.current(id(course), team, practice, c))
                .hasValueSatisfying(read -> assertHidden(read, State.UNAVAILABLE));
        assertThat(reads.currentForTeam(id(course), team)).isEmpty();

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);

        assertReadable(reads.revision(id(course), team, revision, c));
        assertThat(reads.current(id(course), team, practice, c)).hasValueSatisfying(this::assertReadable);
        assertThat(reads.currentForTeam(id(course), team)).singleElement().satisfies(read -> {
            assertThat(read.revisionId()).isEqualTo(revision);
            assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE);
        });
    }

    @Test
    void shouldWithholdOnlyGuidanceThatCitesARestrictedDecisionSource() {
        UUID cleanVersion = teams.version(course, board, c);
        UUID revision = guidance(sealedResult(cleanVersion, SEALED), NOW);
        long restrictedBoard = teams.teamItem(course, team, "team.board");
        UUID restrictedVersion = teams.version(course, restrictedBoard, a);
        UUID decision = teams.decision(course, team, restrictedVersion, practice, c);
        teams.decisionSource(course, team, revision, decision);

        var otherPractice = practices.create(new PracticeVersionService.NewPractice(
                id(course),
                "other-" + UUID.randomUUID().toString().substring(0, 8),
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                c));
        long otherId = Objects.requireNonNull(otherPractice.getId());
        var otherScenario =
                new ReviewIntegrationData.Scenario(course, scenario.account(), otherPractice, scenario.item());
        UUID otherResult = teams.result(
                otherScenario, "TEAM", team, "SUBMITTED_VERSION", item, cleanVersion.toString(), null, SEALED);
        teams.link(course, otherResult, team);
        UUID otherAdvice = teams.advice(course, team, otherId);
        UUID otherRevision = teams.revision(course, team, otherAdvice, NOW);
        teams.source(course, team, otherRevision, otherResult, null, cleanVersion);

        assertReadable(reads.revision(id(course), team, revision, c));
        assertThat(reads.currentForTeam(id(course), team))
                .extracting(TeamGuidanceSince::revisionId)
                .contains(revision, otherRevision);

        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", a);

        assertHidden(reads.revision(id(course), team, revision, c), State.UNAVAILABLE);
        assertThat(reads.current(id(course), team, practice, c))
                .hasValueSatisfying(read -> assertHidden(read, State.UNAVAILABLE));
        assertReadable(reads.revision(id(course), team, otherRevision, c));
        assertThat(reads.currentForTeam(id(course), team))
                .extracting(TeamGuidanceSince::revisionId)
                .contains(otherRevision)
                .doesNotContain(revision);
    }

    @Test
    void shouldGiveGuidanceToWorkspaceAdministratorsOnlyAsTeamMembers() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);

        for (long staff : new long[] {account(WorkspaceRole.OWNER), account(WorkspaceRole.ADMIN)}) {
            assertHidden(reads.revision(id(course), team, revision, staff), State.MISSING);
            assertThat(reads.current(id(course), team, practice, staff)).isEmpty();

            teams.join(course, team, staff, JOINED);
            assertReadable(reads.revision(id(course), team, revision, staff));
            assertThat(reads.current(id(course), team, practice, staff)).hasValueSatisfying(this::assertReadable);
        }
    }

    @Test
    void shouldFindNothingForStaffWhoseAccountIsBlocked() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);
        long blocked = account(WorkspaceRole.ADMIN, Account.Status.BLOCKED);

        assertHidden(reads.revision(id(course), team, revision, blocked), State.MISSING);
        assertThat(reads.current(id(course), team, practice, blocked)).isEmpty();
    }

    @Test
    void shouldFindNothingForAFormerMemberOrAWorkspaceMemberOutsideTheTeam() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, a);

        for (long reader : new long[] {a, account()}) {
            assertHidden(reads.revision(id(course), team, revision, reader), State.MISSING);
            assertThat(reads.current(id(course), team, practice, reader)).isEmpty();
        }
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
    void shouldGiveTheTeamItsCurrentGuidanceWhenEveryoneJoined() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), BEFORE);

        assertThat(reads.currentForTeam(id(course), team)).singleElement().satisfies(read -> {
            assertThat(read.revisionId()).isEqualTo(revision);
            assertThat(read.practiceId()).isEqualTo(practice);
            assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE);
            assertThat(read.writtenAt()).isBefore(JOINED);
        });
    }

    @Test
    void shouldReturnTheEarliestSealOfTheReviewsTheTeamGuidanceRestsOn() {
        Instant earlier = NOW.minus(Duration.ofMinutes(30));
        UUID first = sealedResult(teams.version(course, board, a), earlier);
        UUID second = sealedResult(teams.version(course, board, a), NOW);
        UUID revision = guidance(first, NOW);
        teams.source(course, team, revision, second, null, observedVersion(second));

        assertThat(reads.currentForTeam(id(course), team))
                .singleElement()
                .satisfies(read -> assertThat(read.earliestSeal()).isBefore(NOW.minus(Duration.ofMinutes(29))));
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
        assertThat(reads.currentForTeam(id(course), team))
                .singleElement()
                .satisfies(read -> assertThat(read.revisionId()).isEqualTo(revision));
    }

    @Test
    void shouldGiveALaterMemberARevisionThatAlsoRestsOnAReviewSealedBeforeTheJoin() {
        UUID earlier = sealedResult(teams.version(course, board, a), SEALED);
        UUID later = sealedResult(teams.version(course, board, a), NOW);
        UUID revision = guidance(later, NOW);
        teams.source(course, team, revision, earlier, null, observedVersion(earlier));

        assertReadable(reads.revision(id(course), team, revision, c));
        assertThat(reads.currentForTeam(id(course), team))
                .singleElement()
                .satisfies(read -> assertThat(read.earliestSeal()).isBefore(JOINED));
    }

    @Test
    void shouldGiveALaterMemberARevisionWrittenBeforeTheJoinOnAReviewSealedAfterIt() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), NOW), SEALED);

        assertReadable(reads.revision(id(course), team, revision, c));
    }

    @Test
    void shouldLeaveAStaleRevisionOutOfTheTeamRead() {
        UUID expiring = teams.version(course, board, a);
        guidance(sealedResult(expiring, NOW), NOW);
        assertThat(reads.currentForTeam(id(course), team)).hasSize(1);

        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?", expiring);

        assertThat(reads.currentForTeam(id(course), team)).isEmpty();
    }

    @Test
    void shouldLeaveARetiredEntryOutOfTheTeamRead() {
        guidance(sealedResult(teams.version(course, board, a), NOW), NOW);
        assertThat(reads.currentForTeam(id(course), team)).hasSize(1);

        jdbc.update(
                "UPDATE team_advice SET state = 'RETIRED', retire_reason = 'RESOLVED', retired_at = now(),"
                        + " version = version + 1 WHERE id = ?",
                advice);

        assertThat(reads.currentForTeam(id(course), team)).isEmpty();
    }

    @Test
    void shouldReadAsUnavailableWhenASourceReviewHasNeitherASealNorAClose() {
        UUID open = teams.openResult(
                scenario, team, item, teams.version(course, board, a).toString());
        teams.link(course, open, team);
        UUID revision = guidance(open, NOW);

        assertHidden(reads.revision(id(course), team, revision, a), State.UNAVAILABLE);
        assertThat(reads.current(id(course), team, practice, a))
                .hasValueSatisfying(read -> assertHidden(read, State.UNAVAILABLE));
        assertThat(reads.currentForTeam(id(course), team)).isEmpty();
    }

    @Test
    void shouldFindNothingThroughAnotherWorkspace() {
        UUID revision = guidance(sealedResult(teams.version(course, board, a), SEALED), SEALED);
        var elsewhere = data.inAnotherWorkspace(scenario).workspace();
        teams.teamMentoring(elsewhere, true);
        long other = id(elsewhere);

        assertHidden(reads.revision(other, team, revision, a), State.MISSING);
        assertThat(reads.current(other, team, practice, a)).isEmpty();
        assertThat(reads.currentForTeam(other, team)).isEmpty();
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

    private void assertReadable(TeamGuidance read) {
        assertThat(read.state()).isEqualTo(State.READABLE);
        assertThat(read.text()).isEqualTo(TeamStorageData.GUIDANCE);
    }

    private static void assertHidden(TeamGuidance read, State state) {
        assertThat(read.state()).isEqualTo(state);
        assertThat(read.text()).isNull();
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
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

    /** Restricts the account's GitHub identity, as an erasure request does. Deleting the returned row lifts it. */
    private UUID restrict(long account) {
        long provider = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(provider);
        identity.setProviderUserKey("S" + UUID.randomUUID().toString().substring(0, 8));
        identity.setTeamKey("");
        identities.save(identity);
        return databaseTestUtils.erase(provider, identity.getProviderUserKey(), "");
    }
}
