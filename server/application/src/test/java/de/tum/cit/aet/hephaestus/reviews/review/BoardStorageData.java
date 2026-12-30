package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Captured boards, their versions and board results, written with SQL as the host routes and a board review would write
 * them. The owner rule hides the captured rows from the application's role, so this writes and counts them as the owner
 * of the tables.
 */
@TestComponent
@RequiredArgsConstructor
public class BoardStorageData {
    /** The element that a captured document holds and an observation cites. */
    public static final String ELEMENT = "1:2";

    private static final long LARGEST_DOCUMENT = 2L * 1024 * 1024;

    private final JdbcClient jdbc;
    private final ItemIndexService index;
    private final ReviewIntegrationData data;
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    public record BoardReview(
            long boardId, UUID sourceKey, UUID versionId, long itemId, UUID reviewId, UUID resultId, UUID problemId) {}

    /** Turns the workspace's board reviews on or off, as an admin does. */
    public void takesBoardReviews(Workspace workspace, boolean on) {
        new BoardReviewRows(jdbc).takesBoardReviews(id(workspace), on);
    }

    /** The Practice Review item of a captured board: the board's id is its source. */
    public long item(Workspace workspace, long boardId) {
        return index.upsert(
                        new ItemRegistration(id(workspace), new ItemKind(ItemKind.CAPTURED_BOARD), boardId, null, null))
                .itemId();
    }

    /** One element, whose text is {@code text}, as the Figma plugin captures a sticky note. */
    public static String document(String text) {
        return """
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"%s","kind":"sticky","parent":null,"text":"%s"}],"limitations":[]}\
                """.formatted(ELEMENT, text);
    }

    /** A version of the board that {@code account} sent. */
    public UUID version(Workspace workspace, long boardId, long account) {
        return version(workspace, boardId, account, "Cups");
    }

    /** The same, with {@code text} as its title and its one element: a captured version never changes. */
    public UUID version(Workspace workspace, long boardId, long account, String text) {
        return version(id(workspace), boardId, account, text, Instant.now());
    }

    /** The same, with the id that the test chose. */
    public void versionWithId(Workspace workspace, long boardId, long account, UUID version) {
        version(version, id(workspace), boardId, account, "Cups", Instant.now());
    }

    private UUID version(long workspace, long boardId, long account, String text, Instant capturedAt) {
        UUID version = UUID.randomUUID();
        version(version, workspace, boardId, account, text, capturedAt);
        return version;
    }

    /** The same, holding {@code document} as the plugin would send it. */
    public UUID versionOf(Workspace workspace, long boardId, long account, String document) {
        UUID version = UUID.randomUUID();
        store(version, id(workspace), boardId, account, "Cups", document, Instant.now());
        return version;
    }

    private void version(UUID version, long workspace, long boardId, long account, String text, Instant capturedAt) {
        store(version, workspace, boardId, account, text, document(text), capturedAt);
    }

    private void store(
            UUID version,
            long workspace,
            long boardId,
            long account,
            String title,
            String document,
            Instant capturedAt) {
        byte[] content = document.getBytes(StandardCharsets.UTF_8);
        owner.update(
                "INSERT INTO captured_version(id, workspace_id, account_id, work_id, sequence_number, request_key,"
                        + " title, content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, (SELECT coalesce(max(sequence_number), 0) + 1 FROM captured_version"
                        + " WHERE work_id = ?), gen_random_uuid(), ?, ?, encode(sha256(?), 'hex'), 'figma-selection', 1,"
                        + " 'WHOLE_PAGE', ?, ?)",
                version,
                workspace,
                account,
                boardId,
                boardId,
                title,
                content,
                content,
                Timestamp.from(capturedAt),
                Timestamp.from(capturedAt.plus(Duration.ofDays(90))));
    }

    /** A new board and its closed review, which {@code requester} asked for. Every text of both is {@code marker}. */
    @Transactional
    public BoardReview review(
            ReviewIntegrationData.Scenario scenario, long requester, String marker, Instant recordedAt) {
        return review(scenario, requester, marker, recordedAt, marker, document(marker));
    }

    /** The sender can name the submission separately from the contents that the review cites. */
    @Transactional
    public BoardReview review(
            ReviewIntegrationData.Scenario scenario,
            long requester,
            String marker,
            Instant recordedAt,
            String title,
            String document) {
        long workspace = id(scenario.workspace());
        long board = BoardRows.board(workspace);
        UUID source = Objects.requireNonNull(
                owner.queryForObject("SELECT source_key FROM captured_work WHERE id = ?", UUID.class, board));
        UUID version = UUID.randomUUID();
        store(version, workspace, board, requester, title, document, recordedAt.minusSeconds(60));
        long item = item(scenario.workspace(), board);
        UUID result = observation(scenario, requester, item, version, marker, recordedAt);
        return new BoardReview(board, source, version, item, reviewOf(result), result, problemOf(result));
    }

    /** A closed review of {@code version} that {@code requester} asked for, with its observation. */
    @Transactional
    public UUID observation(
            ReviewIntegrationData.Scenario scenario,
            long requester,
            long item,
            UUID version,
            String marker,
            Instant recordedAt) {
        String citation = """
                [{"sourceKind":"design.work.elements","anchor":{"versionId":"%s","snapshotKey":"main",
                  "elementId":"%s","kind":"figma.sticky","labelAtCapture":"Sticky note"}}]
                """.formatted(version, ELEMENT);
        UUID result = resultWithProblemCitations(scenario, item, version, recordedAt, citation);
        UUID review = reviewOf(result);
        Timestamp at = Timestamp.from(recordedAt);
        // A result and the requester of a review never change, so the guards refuse these fixture writes.
        jdbc.sql("SET LOCAL session_replication_role = replica").update();
        jdbc.sql("UPDATE review SET requested_by_id = :requester, status = 'COMPLETE', sealed_at = :at,"
                        + " completed_at = :at WHERE id = :review")
                .param("requester", requester)
                .param("at", at)
                .param("review", review)
                .update();
        jdbc.sql("""
                UPDATE review_item SET state = 'JUDGED', detail = jsonb_build_object('custody',
                  jsonb_build_object('complete', true, 'refused', false, 'repositoryIds', '[]'::jsonb,
                    'sourceJobIds', '[]'::jsonb)) WHERE review_id = :review
                """).param("review", review).update();
        jdbc.sql("UPDATE result SET summary = :marker, explanation = :marker, ended_at = NULL, end_reason = NULL"
                        + " WHERE id = :result")
                .param("marker", marker)
                .param("result", result)
                .update();
        jdbc.sql("UPDATE problem SET summary = :marker, explanation = :marker, next_step = :marker"
                        + " WHERE result_id = :result")
                .param("marker", marker)
                .param("result", result)
                .update();
        jdbc.sql("SET LOCAL session_replication_role = origin").update();
        return result;
    }

    private UUID reviewOf(UUID result) {
        return jdbc.sql("SELECT review_id FROM result WHERE id = :result")
                .param("result", result)
                .query(UUID.class)
                .single();
    }

    /** One captured board whose stored versions hold {@code bytes} together, and that no review read. */
    public void stored(long workspace, long account, long bytes) {
        stored(UUID.randomUUID(), workspace, account, bytes);
    }

    /** The same, for the board that the editor names with this source key. */
    public void stored(UUID source, long workspace, long account, long bytes) {
        int versions = 0;
        long board = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO captured_work(workspace_id, kind, source_key, created_at)"
                        + " VALUES (?, 'design.board', ?, now()) RETURNING id",
                Long.class,
                workspace,
                source));
        for (long left = bytes; left > 0; left -= LARGEST_DOCUMENT)
            owner.update(
                    "INSERT INTO captured_version(id, workspace_id, account_id, work_id, sequence_number, request_key,"
                            + " content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)"
                            + " SELECT gen_random_uuid(), ?, ?, ?, ?, gen_random_uuid(), convert_to(repeat('x', ?), 'UTF8'),"
                            + " repeat('b', 64), 'figma-selection', 1, 'WHOLE_PAGE', now(), now() + interval '90 days'",
                    workspace,
                    account,
                    board,
                    ++versions,
                    (int) Math.min(left, LARGEST_DOCUMENT));
    }

    /** Moves the version's capture so far back that its time has ended. The table refuses every update to others. */
    public void expire(UUID version) {
        // The driver sends the three statements as one implicit transaction.
        owner.execute("ALTER TABLE captured_version DISABLE TRIGGER trg_captured_version_unchanged;"
                + " UPDATE captured_version SET captured_at = captured_at - interval '400 days',"
                + " expires_at = expires_at - interval '400 days' WHERE id = '" + version + "';"
                + " ALTER TABLE captured_version ENABLE TRIGGER trg_captured_version_unchanged");
    }

    /** How much of the page the stored version holds, as its row says it. */
    public String extent(UUID version) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT extent FROM captured_version WHERE id = ?", String.class, version));
    }

    public long boards(long workspace) {
        return count("captured_work", workspace);
    }

    public long versions(long workspace) {
        return count("captured_version", workspace);
    }

    private long count(String table, long workspace) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, workspace));
    }

    /**
     * A result with no problem on {@code itemId} at {@code itemVersion}, from a review with this audience: a copy of a
     * personal result of the scenario, its review, its pinned practice and its frozen assignment. The copy is ended, so
     * several copies on one item and practice are not current at once; a link does not depend on it.
     */
    public UUID result(
            ReviewIntegrationData.Scenario scenario,
            ReviewAudience audience,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person) {
        return result(scenario, audience, versionKind, itemId, itemVersion, person, Instant.now());
    }

    /** The same, recorded at {@code recordedAt}: its seal. */
    public UUID result(
            ReviewIntegrationData.Scenario scenario,
            ReviewAudience audience,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person,
            Instant recordedAt) {
        return copy(
                scenario,
                ResultOutcome.DOES_NOT_APPLY,
                audience,
                versionKind,
                itemId,
                itemVersion,
                person,
                recordedAt,
                false,
                null,
                null);
    }

    /** A submitted version's observation with the given evidence already admitted. */
    @Transactional
    public UUID resultWithEvidence(
            ReviewIntegrationData.Scenario scenario, long item, UUID version, Instant at, String evidence) {
        return copy(
                scenario,
                ResultOutcome.MET,
                ReviewAudience.BOARD,
                "SUBMITTED_VERSION",
                item,
                version.toString(),
                null,
                at,
                false,
                evidence,
                null);
    }

    /**
     * A board review's observation that is not met, about nobody, with its citations on its one problem. The review's
     * requester is the scenario's account.
     */
    @Transactional
    public UUID resultWithProblemCitations(
            ReviewIntegrationData.Scenario scenario, long item, UUID version, Instant at, String problemCitations) {
        return copy(
                scenario,
                ResultOutcome.NOT_MET,
                ReviewAudience.BOARD,
                "SUBMITTED_VERSION",
                item,
                version.toString(),
                null,
                at,
                false,
                "{\"citations\":[]}",
                problemCitations);
    }

    /** A board review's result on {@code itemVersion} whose review is still running: it has no seal and no close. */
    public UUID openResult(ReviewIntegrationData.Scenario scenario, long itemId, String itemVersion) {
        return copy(
                scenario,
                ResultOutcome.DOES_NOT_APPLY,
                ReviewAudience.BOARD,
                "SUBMITTED_VERSION",
                itemId,
                itemVersion,
                null,
                Instant.now(),
                true,
                null,
                null);
    }

    /**
     * The same, but the result is not met and has one problem, a copy of the scenario's problem. One transaction
     * writes both, because a result that is not met must have a problem when it commits.
     */
    @Transactional
    public UUID resultWithProblem(
            ReviewIntegrationData.Scenario scenario,
            ReviewAudience audience,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person,
            Instant recordedAt) {
        return copy(
                scenario,
                ResultOutcome.NOT_MET,
                audience,
                versionKind,
                itemId,
                itemVersion,
                person,
                recordedAt,
                false,
                null,
                null);
    }

    /** The one problem of a result. */
    public UUID problemOf(UUID result) {
        return jdbc.sql("SELECT id FROM problem WHERE result_id = :result")
                .param("result", result)
                .query(UUID.class)
                .single();
    }

    private UUID copy(
            ReviewIntegrationData.Scenario scenario,
            ResultOutcome outcome,
            ReviewAudience audience,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person,
            Instant recordedAt,
            boolean open,
            @Nullable String evidence,
            @Nullable String problemCitations) {
        Result base = data.result(scenario, outcome, recordedAt, recordedAt, itemVersion);
        long ws = id(scenario.workspace());
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        // A running review has neither a close nor a seal.
        String running = open ? ", 'status', 'RUNNING', 'completed_at', NULL, 'sealed_at', NULL" : "";
        jdbc.sql("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', CAST(:review AS text), 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL,
                  'item_id', CAST(:item AS bigint), 'audience', CAST(:audience AS text),
                  'item_kind', (SELECT kind FROM item WHERE id = :item),
                  'requested_by_id', CASE WHEN :audience = 'BOARD' THEN CAST(:requester AS bigint)
                    ELSE v.requested_by_id END, 'version_kind', CAST(:kind AS text)%s))).*
                FROM review v WHERE v.id = :base AND v.workspace_id = :ws
                """.formatted(running))
                .param("review", review.toString())
                .param("item", itemId)
                .param("audience", audience.name())
                .param("requester", scenario.account().getId())
                .param("kind", versionKind)
                .param("base", base.getReviewId())
                .param("ws", ws)
                .update();
        jdbc.sql("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', CAST(:review AS text)))).*
                FROM review_practice p WHERE p.review_id = :base AND p.workspace_id = :ws
                """)
                .param("review", review.toString())
                .param("base", base.getReviewId())
                .param("ws", ws)
                .update();
        jdbc.sql("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', CAST(:review AS text), 'item_id', CAST(:item AS bigint),
                    'state', 'LISTED', 'job_id', NULL))).*
                FROM review_item m WHERE m.review_id = :base AND m.workspace_id = :ws
                """)
                .param("review", review.toString())
                .param("item", itemId)
                .param("base", base.getReviewId())
                .param("ws", ws)
                .update();
        jdbc.sql("""
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                  'id', CAST(:result AS text), 'review_id', CAST(:review AS text), 'item_id', CAST(:item AS bigint),
                  'person_account_id', CAST(:person AS bigint), 'ended_at', r.recorded_at,
                  'end_reason', 'REPLACED') || CASE WHEN CAST(:evidence AS jsonb) IS NULL THEN '{}'::jsonb
                    ELSE jsonb_build_object('evidence', CAST(:evidence AS jsonb), 'source_kinds', NULL) END)).*
                FROM result r WHERE r.id = :base AND r.workspace_id = :ws
                """)
                .param("result", result.toString())
                .param("review", review.toString())
                .param("item", itemId)
                .param("person", person)
                .param("evidence", evidence)
                .param("base", base.getId())
                .param("ws", ws)
                .update();
        jdbc.sql("""
                INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p) || jsonb_build_object(
                  'id', CAST(gen_random_uuid() AS text), 'result_id', CAST(:result AS text))
                  || CASE WHEN CAST(:citations AS jsonb) IS NULL THEN '{}'::jsonb
                    ELSE jsonb_build_object('citations', CAST(:citations AS jsonb)) END)).*
                FROM problem p WHERE p.result_id = :base AND p.workspace_id = :ws
                """)
                .param("result", result.toString())
                .param("citations", problemCitations)
                .param("base", base.getId())
                .param("ws", ws)
                .update();
        // The personal original ends, so the next copy's original is the current result of its practice and item.
        jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :base AND workspace_id"
                        + " = :ws")
                .param("base", base.getId())
                .param("ws", ws)
                .update();
        return result;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
