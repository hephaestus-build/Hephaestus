package de.tum.cit.aet.hephaestus.practices.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
 * Which sealed rows the team mentor reads for a team review (RV3 § 5.2, RT0). A team review is written with SQL as a
 * copy of a personal one, as in {@code TeamResultStorageIntegrationTest}. The database already refuses a link to a
 * result with a person, a scan or a trial, so those states cannot be seeded; the reader's own predicates for them are a
 * second guard.
 */
class SealedReviewReadsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SealedReviewReads reads;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    /** The personal result that each team review's rows are copied from. */
    private final Map<UUID, Result> bases = new HashMap<>();

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long student;
    private UUID team;
    private long teamItem;
    private UUID version;
    private long item;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        student = account();
        team = team(student);
        teamItem = teamItem(team);
        version = version(teamItem, student);
        item = item(teamItem);
    }

    @Test
    void shouldReturnTheResultsAndProblemsOfTheTeamsReview() {
        UUID review = review("TEAM");
        UUID notMet = result(review, null, true, false);
        link(notMet);

        assertThat(reads.forTeam(id(course), team, review)).singleElement().satisfies(snapshot -> {
            assertThat(snapshot.id()).isEqualTo(notMet);
            assertThat(snapshot.problems())
                    .extracting(AdmittedProblemSnapshot::id)
                    .containsExactly(problemOf(notMet));
        });
    }

    @Test
    void shouldReturnNothingForAnotherTeamWorkspaceOrReview() {
        UUID review = review("TEAM");
        link(result(review, null, false, false));
        UUID classmatesTeam = team(account());

        assertThat(reads.forTeam(id(course), classmatesTeam, review)).isEmpty();
        assertThat(reads.forTeam(id(data.scenario().workspace()), team, review)).isEmpty();
        assertThat(reads.forTeam(id(course), team, review("TEAM"))).isEmpty();
    }

    @Test
    void shouldNeverReturnAPersonsResultOnTheTeamsReview() {
        UUID review = review("TEAM");
        UUID teams = result(review, null, false, false);
        link(teams);
        UUID persons = result(review, student, false, true);

        assertThat(reads.forTeam(id(course), team, review))
                .extracting(AdmittedResultSnapshot::id)
                .containsExactly(teams)
                .doesNotContain(persons);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEGACY", "MENTOR", "WORK_PLACE", "OBSERVATIONS"})
    void shouldReturnNothingWhenTheTeamMentorDoesNotProduceTheReview(String producer) {
        UUID review = review(producer);
        link(result(review, null, false, false));

        assertThat(reads.forTeam(id(course), team, review)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"WITHDRAWN", "EXPIRED", "ERASED"})
    void shouldReturnNothingWhenTheVersionEnded(String state) {
        UUID review = review("TEAM");
        link(result(review, null, false, false));

        jdbc.update(
                "UPDATE team_item_version SET state = ?, title = NULL,"
                        + " submitted_by = CASE WHEN ? = 'ERASED' THEN NULL ELSE submitted_by END"
                        + " WHERE id = ? AND workspace_id = ?",
                state,
                state,
                version,
                id(course));

        assertThat(reads.forTeam(id(course), team, review)).isEmpty();
    }

    /** #5223: an erasure that froze a result deletes it later; until then, and while it waits to resume, none reads. */
    @ParameterizedTest
    @ValueSource(strings = {"ERASING", "FAILED"})
    void shouldReturnNothingWhileAnActiveErasureFrozeOneOfTheResults(String state) {
        UUID review = review("TEAM");
        UUID frozen = result(review, null, true, false);
        link(frozen);
        UUID request = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, ?, now(), now() + interval '1 day', 0, ?, '{}', '{}')",
                request,
                state,
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + frozen + "\",\"workspace_id\":\"" + id(course)
                        + "\"}}]}}");

        assertThat(reads.forTeam(id(course), team, review)).isEmpty();

        jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
        assertThat(reads.forTeam(id(course), team, review))
                .as("the same review once no erasure holds the result")
                .singleElement()
                .extracting(AdmittedResultSnapshot::id)
                .isEqualTo(frozen);
    }

    @Test
    void shouldReturnNothingWhenTheVersionIsPastItsExpiryDate() {
        UUID review = review("TEAM");
        link(result(review, null, false, false));

        jdbc.update(
                "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ? AND workspace_id = ?",
                version,
                id(course));

        assertThat(reads.forTeam(id(course), team, review)).isEmpty();
    }

    @Test
    void shouldReturnNothingWhenTheItemIsRemoved() {
        UUID review = review("TEAM");
        link(result(review, null, false, false));

        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ? AND workspace_id = ?", teamItem, id(course));

        assertThat(reads.forTeam(id(course), team, review)).isEmpty();
    }

    @Test
    void shouldReturnNothingWhenTheTeamIsRemoved() {
        UUID review = review("TEAM");
        link(result(review, null, false, false));

        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", team, id(course));

        assertThat(reads.forTeam(id(course), team, review)).isEmpty();
    }

    @Test
    void shouldReturnTheResultsAndProblemsThatTheOwnersMentorReviewRecordedForThem() {
        Result notMet = owned(ResultOutcome.NOT_MET, "MENTOR");

        assertThat(reads.forOwner(id(course), notMet.getReviewId(), owner()))
                .singleElement()
                .satisfies(snapshot -> {
                    assertThat(snapshot.id()).isEqualTo(notMet.getId());
                    assertThat(snapshot.problems())
                            .extracting(AdmittedProblemSnapshot::id)
                            .containsExactly(problemOf(notMet.getId()));
                });
    }

    @Test
    void shouldReturnNothingForAnotherPersonWorkspaceOrReview() {
        Result owned = owned(ResultOutcome.MET, "MENTOR");

        assertThat(reads.forOwner(id(course), owned.getReviewId(), student)).isEmpty();
        assertThat(reads.forOwner(id(data.scenario().workspace()), owned.getReviewId(), owner()))
                .isEmpty();
        assertThat(reads.forOwner(id(course), UUID.randomUUID(), owner())).isEmpty();
    }

    /** Canary: a review that also holds another person's result gives the owner only their own. */
    @Test
    void shouldReturnOnlyTheOwnersResultWhenTheReviewAlsoHoldsAnotherPersons() {
        Result owned = owned(ResultOutcome.MET, "MENTOR");
        UUID other = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                  || jsonb_build_object('id', ?::text, 'person_account_id', ?::bigint))).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """, other.toString(), student, owned.getId(), id(course));

        assertThat(reads.forOwner(id(course), owned.getReviewId(), owner()))
                .extracting(AdmittedResultSnapshot::id)
                .containsExactly(owned.getId())
                .doesNotContain(other);
    }

    /** Canary: a result of the same review that names no person, such as a team's, never reaches the owner. */
    @Test
    void shouldNeverReturnAResultThatNamesNoPerson() {
        Result owned = owned(ResultOutcome.MET, "MENTOR");
        UUID nobodys = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                  || jsonb_build_object('id', ?::text, 'person_account_id', NULL))).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """, nobodys.toString(), owned.getId(), id(course));

        assertThat(reads.forOwner(id(course), owned.getReviewId(), owner()))
                .extracting(AdmittedResultSnapshot::id)
                .containsExactly(owned.getId())
                .doesNotContain(nobodys);
    }

    /** Canary: a person's result on a team review stays the team's content, so the person's page never reads it. */
    @Test
    void shouldReturnNothingToTheOwnerFromATeamReview() {
        UUID review = review("MENTOR");
        result(review, owner(), false, false);

        assertThat(reads.forOwner(id(course), review, owner())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEGACY", "WORK_PLACE", "OBSERVATIONS"})
    void shouldReturnNothingWhenThePersonsMentorDoesNotProduceTheReview(String producer) {
        Result owned = owned(ResultOutcome.MET, producer);

        assertThat(reads.forOwner(id(course), owned.getReviewId(), owner())).isEmpty();
    }

    @Test
    void shouldReturnNothingToTheOwnerFromATrial() {
        Result owned = owned(ResultOutcome.MET, "MENTOR");

        jdbc.update(
                "UPDATE review SET origin = 'TRIAL' WHERE id = ? AND workspace_id = ?",
                owned.getReviewId(),
                id(course));

        assertThat(reads.forOwner(id(course), owned.getReviewId(), owner())).isEmpty();
    }

    @Test
    void shouldReturnNothingToTheOwnerFromAScan() {
        Result owned = owned(ResultOutcome.MET, "MENTOR");

        // A review never changes its version kind; only this fixture turns an item review into a scan.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET kind = 'SCAN', version_kind = 'REPOSITORY_COMMIT', budget_usd = 1"
                            + " WHERE id = ? AND workspace_id = ?",
                    owned.getReviewId(),
                    id(course));
        });

        assertThat(reads.forOwner(id(course), owned.getReviewId(), owner())).isEmpty();
    }

    @Test
    void shouldReturnNothingForTheOwnerWhenTheReviewedItemIsRemoved() {
        Result owned = owned(ResultOutcome.MET, "MENTOR");

        jdbc.update(
                "UPDATE item SET removed_at = now() WHERE id = ? AND workspace_id = ?", owned.getItemId(), id(course));

        assertThat(reads.forOwner(id(course), owned.getReviewId(), owner())).isEmpty();
    }

    @Test
    void shouldReturnNothingToTheOwnerWhileAnActiveErasureFrozeTheirResult() {
        Result frozen = owned(ResultOutcome.NOT_MET, "MENTOR");
        UUID request = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                request,
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + frozen.getId() + "\",\"workspace_id\":\""
                        + id(course) + "\"}}]}}");

        assertThat(reads.forOwner(id(course), frozen.getReviewId(), owner())).isEmpty();

        jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
        assertThat(reads.forOwner(id(course), frozen.getReviewId(), owner()))
                .as("the same review once no erasure holds the result")
                .singleElement()
                .extracting(AdmittedResultSnapshot::id)
                .isEqualTo(frozen.getId());
    }

    /** A result of the scenario's own pull request review for its developer, whose review has this producer. */
    private Result owned(ResultOutcome outcome, String producer) {
        Result result = data.result(scenario, outcome, Instant.now());
        jdbc.update(
                "UPDATE review SET feedback_producer = ? WHERE id = ? AND workspace_id = ?",
                producer,
                result.getReviewId(),
                id(course));
        return result;
    }

    private long owner() {
        return Objects.requireNonNull(scenario.account().getId());
    }

    /** A team review of the version, copied from the scenario's personal review, with this producer. */
    private UUID review(String producer) {
        Result base =
                data.result(scenario, ResultOutcome.DOES_NOT_APPLY, Instant.now(), Instant.now(), version.toString());
        UUID review = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'audience', 'TEAM', 'audience_team_id', ?::text, 'version_kind', 'SUBMITTED_VERSION',
                  'feedback_producer', ?::text))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, review.toString(), item, team.toString(), producer, base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, review.toString(), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ?
                """, review.toString(), item, base.getReviewId(), id(course));
        // The personal original ends, so the next scenario result is the only current one of its practice and item.
        jdbc.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?",
                base.getId(),
                id(course));
        bases.put(review, base);
        return review;
    }

    /**
     * A copy of the review's base result on the team item, ended so that several copies are never current at once. With
     * {@code withProblem}, the copy is {@code NOT_MET} with one problem, written in one statement because the database
     * checks the problem count at the end of the statement. A review holds one claim per practice, item and developer,
     * so a {@code secondClaim} on the same review names no developer.
     */
    private UUID result(UUID review, @Nullable Long person, boolean withProblem, boolean secondClaim) {
        Result base = Objects.requireNonNull(bases.get(review));
        UUID result = UUID.randomUUID();
        String copy = """
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                  'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'person_account_id', ?::bigint,
                  'outcome', ?::text, 'ended_at', r.recorded_at, 'end_reason', 'REPLACED',
                  'evidence', CASE WHEN ?::text = 'DOES_NOT_APPLY' THEN r.evidence
                    ELSE r.evidence - 'inapplicability' END)
                  || CASE WHEN ? THEN jsonb_build_object('developer_id', NULL) ELSE '{}'::jsonb END)).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """;
        if (withProblem) {
            jdbc.update(
                    "WITH copied AS (" + copy + " RETURNING id, workspace_id)"
                            + " INSERT INTO problem(id, workspace_id, result_id, position, severity, summary,"
                            + " explanation, citations, basis) SELECT gen_random_uuid(), workspace_id, id, 0, 'MINOR',"
                            + " 'The route has no fallback', 'The route has no fallback',"
                            + " '[{\"path\":\"context/board.json\",\"startLine\":1,\"endLine\":1}]'::jsonb,"
                            + " '{\"type\":\"duty\",\"criterionQuote\":\"Plan a fallback\",\"event\":0,"
                            + "\"explanation\":\"The route has no fallback\"}'::jsonb FROM copied",
                    result.toString(),
                    review.toString(),
                    item,
                    person,
                    "NOT_MET",
                    "NOT_MET",
                    secondClaim,
                    base.getId(),
                    id(course));
        } else {
            jdbc.update(
                    copy,
                    result.toString(),
                    review.toString(),
                    item,
                    person,
                    "DOES_NOT_APPLY",
                    "DOES_NOT_APPLY",
                    secondClaim,
                    base.getId(),
                    id(course));
        }
        return result;
    }

    private UUID problemOf(UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM problem WHERE result_id = ? AND workspace_id = ?", UUID.class, result, id(course)));
    }

    private void link(UUID result) {
        jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)", result, team, id(course));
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

    private UUID team(long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(course));
        for (long account : accountIds) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    id(course),
                    id,
                    account);
        }
        return id;
    }

    private long teamItem(UUID teamId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                id(course),
                teamId));
    }

    /** The Practice Review item of a team item: its kind and the team item's id as its source (#5464). */
    private long item(long sourceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                id(course),
                sourceId));
    }

    private UUID version(long teamItemId, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, (SELECT count(*) + 1 FROM"
                        + " team_item_version WHERE item_id = ? AND workspace_id = ?), ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                id,
                id(course),
                teamItemId,
                teamItemId,
                id(course),
                account);
        return id;
    }
}
