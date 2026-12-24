package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A board that a member captured, and its closed private review with one observation, written with SQL as the host
 * routes and a run would write them. The owner rule hides the captured rows from the application's role, so this writes
 * and counts them as the owner of the tables.
 */
public final class PrivateReviewRows {
    /** The element that the captured document holds and the observation cites. */
    public static final String ELEMENT = "1:2";

    private static final long LARGEST_DOCUMENT = 2L * 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final TeamStorageData submitted;
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    public PrivateReviewRows(JdbcTemplate jdbc, TransactionTemplate transactions, TeamStorageData submitted) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.submitted = submitted;
    }

    public record PrivateReview(
            long workId, UUID sourceKey, UUID versionId, long itemId, UUID reviewId, UUID resultId, UUID problemId) {}

    /** Every text of the board and of the observation is {@code marker}. */
    public PrivateReview review(
            ReviewIntegrationData.Scenario scenario, long requester, String marker, Instant recordedAt) {
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        long work = Objects.requireNonNull(
                owner.queryForObject("SELECT nextval('public.submitted_work_id_seq')", Long.class));
        UUID source = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        Timestamp captured = Timestamp.from(recordedAt.minusSeconds(60));
        owner.update(
                "INSERT INTO captured_work(id, workspace_id, account_id, kind, source_key, created_at)"
                        + " VALUES (?, ?, ?, 'design.board', ?, ?)",
                work,
                workspace,
                requester,
                source,
                captured);
        owner.update(
                "INSERT INTO captured_version(id, workspace_id, account_id, work_id, sequence_number, request_key,"
                        + " title, content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, 1, gen_random_uuid(), ?, ?, ?, 'figma-selection', 1, 'WHOLE_PAGE', ?, ?)",
                version,
                workspace,
                requester,
                work,
                marker,
                document(marker).getBytes(StandardCharsets.UTF_8),
                "a".repeat(64),
                captured,
                Timestamp.from(captured.toInstant().plus(Duration.ofDays(90))));
        long item = submitted.item(scenario.workspace(), "design.board", work);
        UUID result = observation(scenario, requester, item, version, marker, recordedAt);
        return new PrivateReview(work, source, version, item, reviewOf(result), result, submitted.problemOf(result));
    }

    /** One element, whose text is {@code text}, as the Figma plugin captures a sticky note. */
    public static String document(String text) {
        return """
                {"normalizer":"figma-selection/1","elements":[\
                {"id":"%s","kind":"sticky","parent":null,"text":"%s"}],"limitations":[]}\
                """.formatted(ELEMENT, text);
    }

    /** A closed private review of {@code version} that {@code requester} asked for, with its observation. */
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
        UUID result = Objects.requireNonNull(transactions.execute(
                status -> submitted.privateResultWithProblem(scenario, item, version, recordedAt, citation)));
        UUID review = reviewOf(result);
        Timestamp at = Timestamp.from(recordedAt);
        transactions.executeWithoutResult(status -> {
            // A result and the requester of a review never change, so the guards refuse these fixture writes.
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET requested_by_id = ?, status = 'COMPLETE', sealed_at = ?, completed_at = ?"
                            + " WHERE id = ?",
                    requester,
                    at,
                    at,
                    review);
            jdbc.update("""
                    UPDATE review_item SET result_id = ?, state = 'JUDGED', detail = jsonb_set(detail, '{custody}',
                      jsonb_build_object('complete', true, 'refused', false, 'repositoryIds', '[]'::jsonb,
                        'sourceJobIds', '[]'::jsonb)) WHERE review_id = ?
                    """, result, review);
            jdbc.update(
                    "UPDATE result SET summary = ?, explanation = ?, ended_at = NULL, end_reason = NULL WHERE id = ?",
                    marker,
                    marker,
                    result);
            jdbc.update(
                    "UPDATE problem SET summary = ?, explanation = ?, next_step = ? WHERE result_id = ?",
                    marker,
                    marker,
                    marker,
                    result);
        });
        return result;
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    /** One captured board of the person whose stored versions hold {@code bytes} together, and that no review read. */
    public void stored(long workspace, long account, long bytes) {
        stored(UUID.randomUUID(), workspace, account, bytes);
    }

    /** The same, for the board that the editor names with this source key. */
    public void stored(UUID source, long workspace, long account, long bytes) {
        int versions = 0;
        long work = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO captured_work(workspace_id, account_id, kind, source_key, created_at)"
                        + " VALUES (?, ?, 'design.board', ?, now()) RETURNING id",
                Long.class,
                workspace,
                account,
                source));
        for (long left = bytes; left > 0; left -= LARGEST_DOCUMENT)
            owner.update(
                    "INSERT INTO captured_version(id, workspace_id, account_id, work_id, sequence_number, request_key,"
                            + " content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)"
                            + " SELECT gen_random_uuid(), ?, ?, ?, ?, gen_random_uuid(), convert_to(repeat('x', ?), 'UTF8'),"
                            + " repeat('b', 64), 'figma-selection', 1, 'WHOLE_PAGE', now(), now() + interval '90 days'",
                    workspace,
                    account,
                    work,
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

    public long works(long workspace) {
        return count("captured_work", workspace);
    }

    public long versions(long workspace) {
        return count("captured_version", workspace);
    }

    private long count(String table, long workspace) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, workspace));
    }
}
