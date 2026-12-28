package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedBoards;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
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
 * Which sealed rows the mentor reads for a board review and for a person's review. A board review is written with SQL as
 * a copy of a personal one. The reader's own predicates for states that no review reaches are a second guard.
 */
class SealedReviewReadsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SealedReviewReads reads;

    @Autowired
    private ReviewedBoards reviewedBoards;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private BoardStorageData boards;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    /** The personal result that each board review's rows are copied from. */
    private final Map<UUID, Result> bases = new HashMap<>();

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long student;
    private long board;
    private UUID version;
    private long item;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        student = account();
        board = BoardRows.board(id(course));
        item = boards.item(course, board);
        version = version();
    }

    @Test
    void shouldReturnTheResultsAndProblemsOfTheBoardReview() {
        UUID review = review("BOARD");
        UUID notMet = result(review, null, true);

        assertThat(reads.forBoard(id(course), board, review)).singleElement().satisfies(row -> {
            assertThat(row.result().id()).isEqualTo(notMet);
            assertThat(row.versionId()).isEqualTo(version);
            assertThat(row.recordedAt()).isEqualTo(recordedAt(notMet));
            assertThat(row.problemIdentities()).containsExactly(entry(problemOf(notMet), "key:route-fallback"));
            assertThat(row.result().problems())
                    .extracting(AdmittedProblemSnapshot::id)
                    .containsExactly(problemOf(notMet));
        });
    }

    /** A version that was deleted, or that is no version of the board, is not available. */
    @Test
    void shouldNameTheVersionsOfTheBoardThatAreNoLongerAvailable() {
        UUID deleted = version();
        delete(deleted);
        UUID unknown = UUID.randomUUID();

        assertThat(reviewedBoards.endedVersions(id(course), board, List.of(version, deleted, unknown)))
                .containsExactlyInAnyOrder(deleted, unknown);
    }

    @Test
    void shouldReturnNothingForAnotherBoardWorkspaceOrReview() {
        UUID review = review("BOARD");
        result(review, null, false);
        long another = BoardRows.board(id(course));
        boards.item(course, another);

        assertThat(reads.forBoard(id(course), another, review)).isEmpty();
        assertThat(reads.forBoard(id(data.scenario().workspace()), board, review))
                .isEmpty();
        assertThat(reads.forBoard(id(course), board, review("BOARD"))).isEmpty();
    }

    @Test
    void shouldNeverReturnAPersonsResultOnTheBoardReview() {
        UUID review = review("BOARD");
        UUID boardsOwn = result(review, null, false);
        UUID persons = result(review, student, false);

        assertThat(reads.forBoard(id(course), board, review))
                .extracting(row -> row.result().id())
                .containsExactly(boardsOwn)
                .doesNotContain(persons);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEGACY", "MENTOR", "WORK_PLACE", "OBSERVATIONS"})
    void shouldReturnNothingWhenTheBoardProducerDoesNotTakeTheReview(String producer) {
        UUID review = review(producer);
        result(review, null, false);

        assertThat(reads.forBoard(id(course), board, review)).isEmpty();
    }

    @Test
    void shouldReturnNothingWhenTheVersionWasDeleted() {
        UUID review = review("BOARD");
        result(review, null, false);

        delete(version);

        assertThat(reads.forBoard(id(course), board, review)).isEmpty();
    }

    /** #5223: an erasure that froze a result deletes it later; until then, and while it waits to resume, none reads. */
    @ParameterizedTest
    @ValueSource(strings = {"ERASING", "FAILED"})
    void shouldReturnNothingWhileAnActiveErasureFrozeOneOfTheResults(String state) {
        UUID review = review("BOARD");
        UUID frozen = result(review, null, true);
        UUID request = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, ?, now(), now() + interval '1 day', 0, ?, '{}', '{}')",
                request,
                state,
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + frozen + "\",\"workspace_id\":\"" + id(course)
                        + "\"}}]}}");

        assertThat(reads.forBoard(id(course), board, review)).isEmpty();

        jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
        assertThat(reads.forBoard(id(course), board, review))
                .as("the same review once no erasure holds the result")
                .singleElement()
                .extracting(row -> row.result().id())
                .isEqualTo(frozen);
    }

    @Test
    void shouldWithholdSealedProofWhileTheSubmitterIsRestricted() {
        UUID review = review("BOARD");
        UUID observation = result(review, null, true);
        assertThat(reads.forBoard(id(course), board, review))
                .extracting(row -> row.result().id())
                .containsExactly(observation);

        UUID restriction = restrict(student);
        assertThat(reads.forBoard(id(course), board, review)).isEmpty();

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);
        assertThat(reads.forBoard(id(course), board, review)).singleElement().satisfies(row -> {
            assertThat(row.result().id()).isEqualTo(observation);
            assertThat(row.result().problems())
                    .extracting(AdmittedProblemSnapshot::id)
                    .containsExactly(problemOf(observation));
        });
    }

    @Test
    void shouldReturnNothingWhenTheVersionIsPastItsExpiryDate() {
        UUID review = review("BOARD");
        result(review, null, false);

        boards.expire(version);

        assertThat(reads.forBoard(id(course), board, review)).isEmpty();
    }

    @Test
    void shouldReadThePreviousReviewOfTheBoard() {
        Instant first = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        UUID previous = review("BOARD", version, first);
        UUID previousResult = result(previous, null, true);
        UUID next = version();
        UUID current = review("BOARD", next, first.plus(1, ChronoUnit.HOURS));
        result(current, null, false);

        assertThat(reads.previousForBoard(id(course), board, current)).hasValueSatisfying(read -> {
            assertThat(read.reviewId()).isEqualTo(previous);
            assertThat(read.sealedAt()).isEqualTo(first);
            assertThat(read.results()).singleElement().satisfies(row -> {
                assertThat(row.result().id()).isEqualTo(previousResult);
                assertThat(row.versionId()).isEqualTo(version);
            });
        });
        assertThat(reads.previousForBoard(id(course), board, previous))
                .as("the first review has none before it")
                .isEmpty();
    }

    /** The previous review is read as {@code forBoard} reads it, so a restriction withholds it too. */
    @Test
    void shouldReadNoPreviousReviewWhileTheSubmitterIsRestricted() {
        Instant first = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        UUID previous = review("BOARD", version, first);
        result(previous, null, true);
        UUID current = review("BOARD", version(), first.plus(1, ChronoUnit.HOURS));
        result(current, null, false);
        assertThat(reads.previousForBoard(id(course), board, current)).isPresent();

        UUID restriction = restrict(student);
        assertThat(reads.previousForBoard(id(course), board, current)).isEmpty();

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);
        assertThat(reads.previousForBoard(id(course), board, current))
                .hasValueSatisfying(read -> assertThat(read.reviewId()).isEqualTo(previous));
    }

    @Test
    void shouldReadNoOlderReviewWhenThePreviousOneReadsNothing() {
        Instant first = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        result(review("BOARD", version, first), null, false);
        UUID middle = version();
        result(review("BOARD", middle, first.plus(1, ChronoUnit.HOURS)), null, false);
        UUID current = review("BOARD", version(), first.plus(2, ChronoUnit.HOURS));
        delete(middle);

        assertThat(reads.previousForBoard(id(course), board, current)).isEmpty();
    }

    /** V66: only a review that the board producer took counts; one of another producer in between is skipped. */
    @Test
    void shouldSkipAReviewOfAnotherProducerBetween() {
        Instant first = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        UUID previous = review("BOARD", version, first);
        result(previous, null, false);
        UUID between = version();
        result(review("OBSERVATIONS", between, first.plus(1, ChronoUnit.HOURS)), null, false);
        UUID current = review("BOARD", version(), first.plus(2, ChronoUnit.HOURS));

        assertThat(reads.previousForBoard(id(course), board, current))
                .map(SealedReviewReads.PreviousBoardReview::reviewId)
                .hasValue(previous);
    }

    @Test
    void shouldReadNoPreviousReviewOfAnotherBoard() {
        Instant first = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        result(review("BOARD", version, first), null, false);
        UUID current = review("BOARD", version(), first.plus(2, ChronoUnit.HOURS));

        long another = BoardRows.board(id(course));
        boards.item(course, another);
        assertThat(reads.previousForBoard(id(course), another, current)).isEmpty();
        assertThat(reads.previousForBoard(id(data.scenario().workspace()), board, current))
                .isEmpty();
    }

    /** SONNET-V5667: an erasure that froze a result of the previous review keeps the whole review out. */
    @Test
    void shouldReadNoPreviousReviewWhileAnErasureFrozeOneOfItsResults() {
        Instant first = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        UUID previous = review("BOARD", version, first);
        UUID frozen = result(previous, null, true);
        UUID current = review("BOARD", version(), first.plus(2, ChronoUnit.HOURS));
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                UUID.randomUUID(),
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + frozen + "\",\"workspace_id\":\"" + id(course)
                        + "\"}}]}}");

        assertThat(reads.previousForBoard(id(course), board, current)).isEmpty();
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
        assertThat(reads.onlyAbout(id(course), owned.getReviewId(), owner())).isTrue();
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
        assertThat(reads.onlyAbout(id(course), owned.getReviewId(), owner())).isFalse();
    }

    /** Canary: a result of the same review that names no person, such as a board's, never reaches the owner. */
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
        assertThat(reads.onlyAbout(id(course), owned.getReviewId(), owner())).isFalse();
    }

    /** Canary: a person's result on a board review stays the board's content, so the person's page never reads it. */
    @Test
    void shouldReturnNothingToTheOwnerFromABoardReview() {
        UUID review = review("MENTOR");
        result(review, owner(), false);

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

        // Only this fixture gives a trial a result.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET kind='TRIAL', origin='TRIAL' WHERE id=? AND workspace_id=?",
                    owned.getReviewId(),
                    id(course));
        });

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

    /** A board review of the version, copied from the scenario's personal review, with this producer. */
    private UUID review(String producer) {
        return review(producer, version, Instant.now());
    }

    /** A board review of {@code reviewed} by {@code producer} that sealed at {@code sealedAt}. */
    private UUID review(String producer, UUID reviewed, Instant sealedAt) {
        Result base = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, sealedAt, sealedAt, reviewed.toString());
        UUID review = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'item_kind', 'design.board', 'audience', 'BOARD', 'version_kind', 'SUBMITTED_VERSION',
                  'feedback_producer', ?::text, 'sealed_at', ?::timestamptz))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, review.toString(), item, producer, Timestamp.from(sealedAt), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, review.toString(), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'item_kind', 'design.board', 'state', 'LISTED',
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
     * A copy of the review's base result on the board item, ended so that several copies are never current at once. With
     * {@code withProblem}, the copy is {@code NOT_MET} with one problem, written in one statement because the database
     * checks the problem count at the end of the statement. A review holds one result of a practice for each person,
     * so a second copy on one review names a person.
     */
    private UUID result(UUID review, @Nullable Long person, boolean withProblem) {
        Result base = Objects.requireNonNull(bases.get(review));
        UUID result = UUID.randomUUID();
        String copy = """
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                  'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'item_kind', 'design.board',
                  'person_account_id', ?::bigint,
                  'outcome', ?::text, 'ended_at', r.recorded_at, 'end_reason', 'REPLACED',
                  'evidence', CASE WHEN ?::text = 'DOES_NOT_APPLY' THEN r.evidence
                    ELSE r.evidence - 'inapplicability' END))).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """;
        if (withProblem) {
            jdbc.update(
                    "WITH copied AS (" + copy + " RETURNING id, workspace_id)"
                            + " INSERT INTO problem(id, workspace_id, result_id, position, severity, summary,"
                            + " explanation, citations, basis, identity) SELECT gen_random_uuid(), workspace_id, id, 0,"
                            + " 'MINOR',"
                            + " 'The route has no fallback', 'The route has no fallback',"
                            + " '[{\"path\":\"context/board.json\",\"startLine\":1,\"endLine\":1}]'::jsonb,"
                            + " '{\"type\":\"duty\",\"criterionQuote\":\"Plan a fallback\",\"event\":0,"
                            + "\"explanation\":\"The route has no fallback\"}'::jsonb, 'key:route-fallback' FROM copied",
                    result.toString(),
                    review.toString(),
                    item,
                    person,
                    "NOT_MET",
                    "NOT_MET",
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
                    base.getId(),
                    id(course));
        }
        return result;
    }

    private Instant recordedAt(UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT recorded_at FROM result WHERE id = ? AND workspace_id = ?", Instant.class, result, id(course)));
    }

    private UUID problemOf(UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM problem WHERE result_id = ? AND workspace_id = ?", UUID.class, result, id(course)));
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

    private UUID version() {
        return boards.version(course, board, student);
    }

    private void delete(UUID version) {
        owner.update("DELETE FROM captured_version WHERE id = ?", version);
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
        identity.setProviderTeamId("");
        identities.save(identity);
        return databaseTestUtils.erase(provider, identity.getProviderUserKey(), "");
    }
}
