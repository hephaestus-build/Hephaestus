package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.reviews.practices.result.TeamObservationReads;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences.Citation;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences.ReadableProblem;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisionReferences.StoredRef;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which problem a team decision may cite, and which stored citation still reads (TEAM-GUIDANCE § 8 v2, D-RW-1). A joined
 * before the first review sealed, C after it; a current member reads the team's whole history (ADR 0167). Each case asks
 * both calls: {@code resolve} reads a stored citation only through a problem that {@code cite} accepts now. Team reviews
 * are written with SQL, because nothing writes them yet.
 */
class TeamDecisionReferencesIntegrationTest extends BaseIntegrationTest {
    private static final Instant NOW = Instant.now();
    private static final Instant JOINED = NOW.minus(Duration.ofHours(4));
    private static final Instant SEALED = NOW.minus(Duration.ofHours(3));
    private static final Instant LATER_JOIN = NOW.minus(Duration.ofHours(2));
    private static final Instant SECOND_SEAL = NOW.minus(Duration.ofHours(1));
    private static final String IDENTITY = "key:problem-1";

    @Autowired
    private TeamDecisionReferences references;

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

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private TeamObservationReads observations;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long practice;
    private long a;
    private long c;
    private UUID team;
    private long board;
    private long item;
    private UUID version;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        teams.teamMentoring(course, true);
        practice = Objects.requireNonNull(scenario.practice().getId());
        a = account();
        c = account();
        team = teams.team(course);
        teams.join(course, team, a, JOINED);
        teams.join(course, team, c, LATER_JOIN);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        version = teams.version(course, board, a);
    }

    @Test
    void shouldCiteAProblemOfASealedTeamReviewAndReadItBack() {
        UUID problem = problem(version, "TEAM", SEALED);

        assertThat(references.cite(ws(), team, problem, a)).contains(new Citation(board, version, practice, IDENTITY));
        assertThat(references.resolve(ws(), team, List.of(stored()), a))
                .containsEntry(stored(), new ReadableProblem(problem, "A recorded problem", practice));
        assertThat(readOnly(() -> references.resolve(ws(), team, List.of(stored()), a)))
                .containsKey(stored());
    }

    @Test
    void shouldCiteAProblemOfAReviewSealedWithObservationsOnly() {
        UUID problem = problem(version, "OBSERVATIONS", SEALED);

        assertThat(references.cite(ws(), team, problem, a)).contains(new Citation(board, version, practice, IDENTITY));
        assertThat(references.resolve(ws(), team, List.of(stored()), a)).containsKey(stored());
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITHDRAWN", "ERASED"})
    void shouldNotCiteWhenTheVersionEnded(String state) {
        UUID problem = problem(version, "TEAM", SEALED);
        jdbc.update(
                "UPDATE team_item_version SET state = ?, title = NULL,"
                        + " submitted_by = CASE WHEN ? = 'ERASED' THEN NULL ELSE submitted_by END"
                        + " WHERE id = ? AND workspace_id = ?",
                state,
                state,
                version,
                ws());

        assertNotCitable(problem, a);
    }

    @Test
    void shouldNotCiteWhenTheVersionIsPastItsExpiryButNotSwept() {
        UUID problem = problem(version, "TEAM", SEALED);
        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ? AND workspace_id ="
                        + " ?",
                version,
                ws());

        assertNotCitable(problem, a);
    }

    @Test
    void shouldFindNothingForAnUnknownProblemOrVersion() {
        problem(version, "TEAM", SEALED);
        // The database links a result only to a version of the team's item, so only a stored citation can name another.
        var unknown = new StoredRef(UUID.randomUUID(), practice, IDENTITY);

        assertThat(references.cite(ws(), team, UUID.randomUUID(), a)).isEmpty();
        assertThat(references.resolve(ws(), team, List.of(unknown), a)).isEmpty();
    }

    @Test
    void shouldCiteForAMemberWhoJoinedAfterTheProducingSeal() {
        UUID problem = problem(version, "TEAM", SEALED);

        assertCitable(problem, a);
        assertCitable(problem, c);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OWNER", "ADMIN"})
    void shouldCiteForWorkspaceAdministratorsOnlyAsTeamMembers(String role) {
        UUID problem = problem(version, "TEAM", SEALED);
        long reader = account(WorkspaceRole.valueOf(role));

        assertNotCitable(problem, reader);
        teams.join(course, team, reader, JOINED);
        assertCitable(problem, reader);
    }

    @Test
    void shouldCiteAReusedObservationForAMemberWhoJoinedBetweenTheSeals() {
        UUID problem = problem(version, "TEAM", SEALED);
        UUID observation = resultOf(problem);
        // Review 2 seals after C joined and reuses review 1's observation for its own item.
        UUID reuse =
                teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, SECOND_SEAL);
        UUID secondReview = reviewOf(reuse);
        seal(secondReview, "TEAM", SECOND_SEAL);
        jdbc.update(
                "UPDATE review_item SET state = 'REUSED', result_id = ? WHERE review_id = ? AND workspace_id = ?",
                observation,
                secondReview,
                ws());

        assertCitable(problem, a);
        assertCitable(problem, c);
    }

    @Test
    void shouldNotCiteAProblemOfAReviewThatIsNeitherSealedNorClosed() {
        UUID problem = problem(version, "TEAM", null);

        assertThat(jdbc.queryForObject(
                        "SELECT sealed_at IS NULL AND completed_at IS NULL FROM review WHERE id = ?",
                        Boolean.class,
                        reviewOf(resultOf(problem))))
                .isTrue();
        assertNotCitable(problem, a);
        // A team's decision list reads in a read-only transaction.
        assertThat(readOnly(() -> references.resolve(ws(), team, List.of(stored()), a)))
                .isEmpty();
        assertThat(readOnly(() -> references.cite(ws(), team, problem, a))).isEmpty();
    }

    /** #5223: an erasure that froze the result deletes it later; until then, and while it waits to resume, none cites. */
    @ParameterizedTest
    @ValueSource(strings = {"ERASING", "FAILED"})
    void shouldNotCiteAProblemWhileAnActiveErasureFrozeItsResult(String state) {
        UUID problem = problem(version, "TEAM", SEALED);
        UUID request = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, ?, now(), now() + interval '1 day', 0, ?, '{}', '{}')",
                request,
                state,
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + resultOf(problem) + "\",\"workspace_id\":\"" + ws()
                        + "\"}}]}}");

        assertNotCitable(problem, a);

        jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
        assertCitable(problem, a);
    }

    @Test
    void shouldNotCiteAProblemOfATrial() {
        UUID problem = problem(version, "TEAM", SEALED);
        // A trial never links its results to a team; only this fixture turns a linked team review into one.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET origin = 'TRIAL' WHERE id = ? AND workspace_id = ?",
                    reviewOf(resultOf(problem)),
                    ws());
        });

        assertNotCitable(problem, a);
    }

    @Test
    void shouldNotCiteAProblemWithoutAnIdentity() {
        UUID problem = problem(version, "TEAM", SEALED);
        jdbc.update("UPDATE problem SET identity = NULL WHERE id = ? AND workspace_id = ?", problem, ws());

        assertNotCitable(problem, a);
    }

    @Test
    void shouldNotCiteAProblemWhoseResultIsNotAdmissibleAsProof() {
        UUID problem = problem(version, "TEAM", SEALED);
        // Only migration writes migrated history, which is never proof; the result's guard refuses this update.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE result SET evidence_version = 0 WHERE id = ? AND workspace_id = ?",
                    resultOf(problem),
                    ws());
        });

        assertNotCitable(problem, a);
    }

    @Test
    void shouldNotCiteAnotherTeamsProblemForAReaderInBothTeams() {
        UUID problem = problem(version, "TEAM", SEALED);
        UUID other = teams.team(course);
        teams.join(course, other, a, JOINED);

        assertThat(references.cite(ws(), team, problem, a)).isPresent();
        assertThat(references.cite(ws(), other, problem, a)).isEmpty();
        assertThat(references.resolve(ws(), other, List.of(stored()), a)).isEmpty();
    }

    @Test
    void shouldReadAStoredCitationAsUnavailableAfterItsResultIsDeleted() {
        UUID problem = problem(version, "TEAM", SEALED);
        assertThat(references.resolve(ws(), team, List.of(stored()), a)).containsKey(stored());

        jdbc.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", resultOf(problem), ws());

        assertNotCitable(problem, a);
    }

    @Test
    void shouldReadAStoredCitationAsUnavailableAfterItsPracticeIsDeleted() {
        problem(version, "TEAM", SEALED);
        assertThat(references.resolve(ws(), team, List.of(stored()), a)).containsKey(stored());

        // A practice with results cannot be deleted, so its review history goes first.
        jdbc.update("DELETE FROM review_item WHERE workspace_id = ? AND practice_id = ?", ws(), practice);
        jdbc.update("DELETE FROM result WHERE workspace_id = ? AND practice_id = ?", ws(), practice);
        jdbc.update("DELETE FROM review_practice WHERE workspace_id = ? AND practice_id = ?", ws(), practice);
        jdbc.update("DELETE FROM practice WHERE workspace_id = ? AND id = ?", ws(), practice);

        assertThat(references.resolve(ws(), team, List.of(stored()), a)).isEmpty();
    }

    @Test
    void shouldResolveABatchByEachRefAndNothingThroughAnotherWorkspace() {
        UUID problem = problem(version, "TEAM", SEALED);
        var otherPractice = new StoredRef(version, practice + 1, IDENTITY);
        var otherIdentity = new StoredRef(version, practice, "key:another");
        var other = data.scenario().workspace();
        teams.teamMentoring(other, true);
        long otherWorkspace = Objects.requireNonNull(other.getId());

        assertThat(references.resolve(ws(), team, List.of(stored(), otherPractice, otherIdentity), a))
                .containsOnlyKeys(stored());
        assertThat(references.resolve(ws(), team, List.of(), a)).isEmpty();
        assertThat(references.cite(otherWorkspace, team, problem, a)).isEmpty();
        assertThat(references.resolve(otherWorkspace, team, List.of(stored()), a))
                .isEmpty();
    }

    /**
     * A problem's summary and its observation enter a model's context. A restricted person who alone submitted the
     * team item withholds both from each reader (LF-BUILD-1). The same submitter unrestricted withholds nothing.
     */
    @Test
    void shouldWithholdTheObservationsOfAnItemWhoseSoleSubmitterIsRestricted() {
        UUID problem = problem(version, "TEAM", SEALED);
        UUID observation = resultOf(problem);
        String submitter = link(a);
        var ref = new SubmittedVersions.Ref(board, version);

        assertCitable(problem, c);
        assertThat(observations.read(ws(), c, team, ref, List.of(observation))).containsOnlyKeys(observation);

        databaseTestUtils.erase(github(), submitter, "");

        assertNotCitable(problem, c);
        assertThat(observations.read(ws(), c, team, ref, List.of(observation))).isEmpty();
    }

    /** {@code read} in a read-only transaction, as a read route runs it. */
    private <T> T readOnly(Supplier<T> read) {
        var template = new TransactionTemplate(transactions);
        template.setReadOnly(true);
        return Objects.requireNonNull(template.execute(status -> read.get()));
    }

    /** Both calls accept the problem for the account. */
    private void assertCitable(UUID problem, long account) {
        assertThat(references.cite(ws(), team, problem, account))
                .contains(new Citation(board, version, practice, IDENTITY));
        assertThat(references.resolve(ws(), team, List.of(stored()), account)).containsKey(stored());
    }

    /** Neither call accepts the problem for the account. */
    private void assertNotCitable(UUID problem, long account) {
        assertThat(references.cite(ws(), team, problem, account)).isEmpty();
        assertThat(references.resolve(ws(), team, List.of(stored()), account)).isEmpty();
    }

    /** The citation that a decision about the problem of {@link #version} stores. */
    private StoredRef stored() {
        return new StoredRef(version, practice, IDENTITY);
    }

    /**
     * The problem of a team review's observation of {@code observed}, linked to the team, with the identity
     * {@link #IDENTITY}, sealed at {@code sealedAt} by {@code producer}, or still running when {@code sealedAt} is null.
     */
    private UUID problem(UUID observed, String producer, @Nullable Instant sealedAt) {
        UUID result = teams.resultWithProblem(
                scenario,
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                item,
                observed.toString(),
                null,
                sealedAt == null ? NOW : sealedAt);
        teams.link(course, result, team);
        if (sealedAt != null) seal(reviewOf(result), producer, sealedAt);
        else
            // The copy starts from a closed review, and a closed review keeps its status: only this fixture reopens
            // one.
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL session_replication_role = replica");
                jdbc.update(
                        "UPDATE review SET feedback_producer = ?, status = 'RUNNING', completed_at = NULL,"
                                + " stop_reason = NULL WHERE id = ? AND workspace_id = ?",
                        producer,
                        reviewOf(result),
                        ws());
            });
        jdbc.update("UPDATE problem SET identity = ? WHERE result_id = ? AND workspace_id = ?", IDENTITY, result, ws());
        return teams.problemOf(result);
    }

    private void seal(UUID review, String producer, Instant sealedAt) {
        jdbc.update(
                "UPDATE review SET feedback_producer = ?, sealed_at = ?, completed_at = ? WHERE id = ? AND workspace_id"
                        + " = ?",
                producer,
                Timestamp.from(sealedAt),
                Timestamp.from(sealedAt),
                review,
                ws());
    }

    private UUID resultOf(UUID problem) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT result_id FROM problem WHERE id = ? AND workspace_id = ?", UUID.class, problem, ws()));
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_id FROM result WHERE id = ? AND workspace_id = ?", UUID.class, result, ws()));
    }

    private long ws() {
        return Objects.requireNonNull(course.getId());
    }

    /** A GitHub identity link of the account; returns its native key. */
    private String link(long account) {
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(github());
        identity.setProviderUserKey("S" + UUID.randomUUID().toString().substring(0, 8));
        identity.setTeamKey("");
        identities.saveAndFlush(identity);
        return identity.getProviderUserKey();
    }

    private long github() {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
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
}
