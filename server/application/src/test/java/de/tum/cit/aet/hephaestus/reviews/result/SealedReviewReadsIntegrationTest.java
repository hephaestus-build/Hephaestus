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
import org.springframework.jdbc.core.simple.JdbcClient;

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
        result(current, null, false);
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
        result(current, null, false);

        assertThat(reads.previousForBoard(id(course), board, current))
                .map(SealedReviewReads.PreviousBoardReview::reviewId)
                .hasValue(previous);
    }

    @Test
    void shouldReadNoPreviousReviewOfAnotherBoard() {
        Instant first = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        result(review("BOARD", version, first), null, false);
        UUID current = review("BOARD", version(), first.plus(2, ChronoUnit.HOURS));
        result(current, null, false);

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
        result(current, null, false);
        jdbc.update(
                "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                        + " counts_json, completed_json) VALUES (?, 'ERASING', now(), now() + interval '1 day', 0, ?,"
                        + " '{}', '{}')",
                UUID.randomUUID(),
                "{\"result\":{\"rows\":[{\"columns\":{\"id\":\"" + frozen + "\",\"workspace_id\":\"" + id(course)
                        + "\"}}]}}");

        assertThat(reads.previousForBoard(id(course), board, current)).isEmpty();
    }

    /** A board review of the version, copied from the scenario's personal review, with this producer. */
    private UUID review(String producer) {
        return review(producer, version, Instant.now());
    }

    /** A board review of {@code reviewed} by {@code producer} whose results are recorded at {@code sealedAt}. */
    private UUID review(String producer, UUID reviewed, Instant sealedAt) {
        Result base = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, sealedAt, sealedAt, reviewed.toString());
        UUID review = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'item_kind', 'design.board', 'audience', 'BOARD', 'version_kind', 'SUBMITTED_VERSION',
                  'feedback_producer', ?::text))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, review.toString(), item, producer, base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, review.toString(), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'item_kind', 'design.board', 'state', 'LISTED',
                    'job_id', NULL))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ?
                """, review.toString(), item, base.getReviewId(), id(course));
        bases.put(review, base);
        return review;
    }

    /** The review's base result and its quote, copied to the board item about {@code person}, or about the board. */
    private static final String COPY = """
            WITH copied AS (
              INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                'id', CAST(:result AS text), 'review_id', CAST(:review AS text), 'item_id', CAST(:item AS bigint),
                'item_kind', 'design.board', 'about_account_id', CAST(:person AS bigint),
                'about_role', CASE WHEN CAST(:person AS bigint) IS NOT NULL THEN 'AUTHOR' END,
                'outcome', CAST(:outcome AS text),
                'warrants', CASE WHEN CAST(:outcome AS text) = 'DOES_NOT_APPLY' THEN r.warrants END))).*
              FROM result r WHERE r.id = :base AND r.workspace_id = :workspace
              RETURNING *),
            quoted AS (
              INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(e) || jsonb_build_object(
                'id', gen_random_uuid(), 'result_id', c.id, 'item_id', c.item_id))).*
              FROM evidence e JOIN copied c ON c.workspace_id = e.workspace_id WHERE e.result_id = :base
              RETURNING *)
            """;

    /** With {@code withProblem}, the copy is {@code NOT_MET} with one problem that rests on the same quote. */
    private UUID result(UUID review, @Nullable Long person, boolean withProblem) {
        Result base = Objects.requireNonNull(bases.get(review));
        UUID result = UUID.randomUUID();
        var copy = COPY + (withProblem ? """
                , found AS (
                  INSERT INTO problem(id, workspace_id, item_id, practice_id, about_account_id, about_role, key)
                  SELECT gen_random_uuid(), workspace_id, item_id, practice_id, about_account_id, about_role,
                    'key:route-fallback' FROM copied RETURNING id),
                seen AS (
                  INSERT INTO sighting(workspace_id, result_id, problem_id, seen, position, severity, statement,
                    explanation, basis)
                  SELECT c.workspace_id, c.id, p.id, true, 0, 'MINOR', 'The route has no fallback',
                    'The route has no fallback', '{"type":"duty","criterionQuote":"Plan a fallback","event":0,
                    "explanation":"The route has no fallback"}'::jsonb
                  FROM copied c CROSS JOIN found p)
                INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(q) || jsonb_build_object(
                  'id', gen_random_uuid(), 'problem_id', p.id, 'ordinal', q.ordinal + 1))).*
                FROM quoted q CROSS JOIN found p
                """ : "SELECT id FROM copied");
        var statement = JdbcClient.create(jdbc)
                .sql(copy)
                .param("result", result.toString())
                .param("review", review.toString())
                .param("item", item)
                .param("person", person)
                .param("outcome", withProblem ? "NOT_MET" : "DOES_NOT_APPLY")
                .param("base", base.getId())
                .param("workspace", id(course));
        if (withProblem) statement.update();
        else statement.query(UUID.class).single();
        return result;
    }

    private Instant recordedAt(UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT recorded_at FROM result WHERE id = ? AND workspace_id = ?", Instant.class, result, id(course)));
    }

    private UUID problemOf(UUID result) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT problem_id FROM sighting WHERE result_id = ? AND workspace_id = ?",
                UUID.class,
                result,
                id(course)));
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
