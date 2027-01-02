package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.BoardElementsAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.evidence.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Captured boards, their versions and board checks, written with SQL as the host routes and a board review would write
 * them. The owner rule hides the captured rows from the application's role, so this writes and counts them as the owner
 * of the tables.
 */
@TestComponent
public class BoardStorageData {
    /** The element that a captured document holds and a check cites. */
    public static final String ELEMENT = "1:2";

    private static final long LARGEST_DOCUMENT = 2L * 1024 * 1024;

    private final JdbcClient jdbc;
    private final ItemIndexService index;
    private final ReviewIntegrationData data;
    private final StoredChecks storedChecks;

    public BoardStorageData(
            @FixtureSql.Rows JdbcClient jdbc,
            ItemIndexService index,
            ReviewIntegrationData data,
            StoredChecks storedChecks) {
        this.jdbc = jdbc;
        this.index = index;
        this.data = data;
        this.storedChecks = storedChecks;
    }

    /** The running test selects the database, after Spring built this bean. */
    private static JdbcTemplate owner() {
        return PostgreSQLTestContainer.ownerJdbc();
    }

    public record BoardReview(
            long boardId, UUID sourceKey, UUID versionId, long itemId, UUID reviewId, UUID checkId, UUID problemId) {}

    /** Turns the workspace's board reviews on or off, as an admin does. */
    public void takesBoardReviews(Workspace workspace, boolean on) {
        new BoardReviewRows(jdbc).takesBoardReviews(id(workspace), on);
    }

    public long item(Workspace workspace, long boardId) {
        long workspaceId = id(workspace);
        return WorkFixtures.inWorkspace(workspaceId, () -> {
                    index.submit(workspaceId, new ItemKind(ItemKind.CAPTURED_BOARD), boardId);
                    return index.findSubmission(workspaceId, ItemKind.CAPTURED_BOARD, boardId);
                })
                .orElseThrow()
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
        owner().update(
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
                owner().queryForObject("SELECT source_key FROM captured_work WHERE id = ?", UUID.class, board));
        UUID version = UUID.randomUUID();
        store(version, workspace, board, requester, title, document, recordedAt.minusSeconds(60));
        long item = item(scenario.workspace(), board);
        var check = check(scenario, requester, item, version, marker, recordedAt);
        return new BoardReview(
                board, source, version, item, check.getReviewId(), check.getId(), problemOf(workspace, check.getId()));
    }

    /** A closed review of {@code version} that {@code requester} asked for, with its check. */
    @Transactional
    public ReviewCheck check(
            ReviewIntegrationData.Scenario scenario,
            long requester,
            long item,
            UUID version,
            String marker,
            Instant recordedAt) {
        var quote = new EvidenceCitation(
                SourceKind.BOARD_ELEMENTS,
                "inputs/" + BoardElementsAdapter.CITED_PATH,
                BoardElementsAdapter.CITED_PATH,
                null,
                null,
                1,
                1,
                marker,
                new CitationProof(
                        CitationVerificationStatus.VERIFIED, "a".repeat(64), CitationVerification.quoteDigest(marker)),
                new ElementAnchor(version.toString(), "main", ELEMENT, "figma.sticky", "Sticky note"));
        var problem = new ProblemCandidate(
                0,
                "problem-1",
                Severity.MAJOR,
                marker,
                marker,
                List.of(quote),
                new IntroducedBasis(0, "The board introduces this problem."),
                marker);
        var answer = new CheckCandidate(
                scenario.practice().id(),
                scenario.practice().versionId(),
                item,
                version.toString(),
                About.WORK,
                CheckOutcome.NOT_MET,
                marker,
                marker,
                new CheckEvidence(List.of(), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of(problem));
        var check = copy(scenario, answer, ReviewAudience.BOARD, "SUBMITTED_VERSION", recordedAt, requester);
        jdbc.sql("""
            UPDATE review_item SET state = 'JUDGED', detail = jsonb_build_object('custody',
              jsonb_build_object('complete', true, 'refused', false, 'repositoryIds', '[]'::jsonb,
                'sourceJobIds', '[]'::jsonb)) WHERE workspace_id = :ws AND review_id = :review
            """)
                .param("ws", check.getWorkspaceId())
                .param("review", check.getReviewId())
                .update();
        BoardAnswerRows.store(
                jdbc,
                check.getWorkspaceId(),
                check.getReviewId(),
                item,
                version.toString(),
                ELEMENT,
                marker,
                recordedAt);
        return check;
    }

    /** One captured board whose stored versions hold {@code bytes} together, and that no review read. */
    public void stored(long workspace, long account, long bytes) {
        stored(UUID.randomUUID(), workspace, account, bytes);
    }

    /** The same, for the board that the editor names with this source key. */
    public void stored(UUID source, long workspace, long account, long bytes) {
        int versions = 0;
        long board = Objects.requireNonNull(owner().queryForObject(
                        "INSERT INTO captured_work(workspace_id, kind, source_key, created_at)"
                                + " VALUES (?, 'figma.board', ?, now()) RETURNING id",
                        Long.class,
                        workspace,
                        source));
        for (long left = bytes; left > 0; left -= LARGEST_DOCUMENT)
            owner().update(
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
        owner().execute("ALTER TABLE captured_version DISABLE TRIGGER trg_captured_version_unchanged;"
                + " UPDATE captured_version SET captured_at = captured_at - interval '10 years',"
                + " expires_at = expires_at - interval '10 years' WHERE id = '" + version + "';"
                + " ALTER TABLE captured_version ENABLE TRIGGER trg_captured_version_unchanged");
    }

    /** How much of the page the stored version holds, as its row says it. */
    public String extent(UUID version) {
        return Objects.requireNonNull(
                owner().queryForObject("SELECT extent FROM captured_version WHERE id = ?", String.class, version));
    }

    public long boards(long workspace) {
        return count("captured_work", workspace);
    }

    public long versions(long workspace) {
        return count("captured_version", workspace);
    }

    private long count(String table, long workspace) {
        return Objects.requireNonNull(owner().queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, workspace));
    }

    /**
     * A check with no problem on {@code itemId} at {@code itemVersion}, recorded at {@code recordedAt} by a review with
     * this audience: the review, its pinned practice and its frozen assignment are copies of those of a personal check
     * of the scenario.
     */
    public UUID check(
            ReviewIntegrationData.Scenario scenario,
            ReviewAudience audience,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person,
            Instant recordedAt) {
        var answer = ReviewIntegrationData.answer(
                scenario,
                itemVersion,
                CheckOutcome.DOES_NOT_APPLY,
                person == null ? About.WORK : data.about(person, scenario),
                WorkflowFacts.empty());
        return copy(
                        scenario,
                        new CheckCandidate(
                                answer.practiceId(),
                                answer.practiceVersionId(),
                                itemId,
                                answer.revision(),
                                answer.about(),
                                answer.outcome(),
                                answer.summary(),
                                answer.explanation(),
                                answer.evidence(),
                                answer.example(),
                                answer.facts(),
                                answer.problems()),
                        audience,
                        versionKind,
                        recordedAt,
                        Objects.requireNonNull(scenario.account().getId()))
                .getId();
    }

    /** The one problem that a check saw. */
    private UUID problemOf(long workspace, UUID check) {
        return jdbc.sql("SELECT problem_id FROM finding WHERE workspace_id = :ws AND check_id = :check AND problem_id"
                        + " IS NOT NULL")
                .param("ws", workspace)
                .param("check", check)
                .query(UUID.class)
                .single();
    }

    /** Stores {@code answer} as the check of a copy of a personal review of the scenario. */
    private ReviewCheck copy(
            ReviewIntegrationData.Scenario scenario,
            CheckCandidate answer,
            ReviewAudience audience,
            String versionKind,
            Instant recordedAt,
            long requester) {
        ReviewCheck base = data.check(scenario, answer.outcome(), recordedAt, recordedAt, answer.revision());
        long ws = id(scenario.workspace());
        UUID review = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
              'id', CAST(:review AS text), 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL,
              'item_id', CAST(:item AS bigint), 'audience', CAST(:audience AS text),
              'item_kind', (SELECT kind FROM item WHERE id = :item AND workspace_id = :ws),
              'requested_by_id', CASE WHEN :audience = 'BOARD' THEN CAST(:requester AS bigint)
                ELSE v.requested_by_id END, 'version_kind', CAST(:kind AS text)))).*
            FROM review v WHERE v.id = :base AND v.workspace_id = :ws
            """)
                .param("review", review.toString())
                .param("item", answer.itemId())
                .param("audience", audience.name())
                .param("requester", requester)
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
                .param("item", answer.itemId())
                .param("base", base.getReviewId())
                .param("ws", ws)
                .update();
        String itemKind = jdbc.sql("SELECT kind FROM item WHERE id = :item AND workspace_id = :ws")
                .param("item", answer.itemId())
                .param("ws", ws)
                .query(String.class)
                .single();
        return storedChecks.store(ws, review, itemKind, answer, null, recordedAt);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
