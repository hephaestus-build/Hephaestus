package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The rows of a project team's discussion, written with SQL because nothing writes them yet: a workspace with a team,
 * its member and a thread for one team review.
 */
abstract class AbstractTeamDiscussionStorageIntegrationTest extends BaseIntegrationTest {

    static final String DIGEST = "a".repeat(64);
    static final UUID SNAPSHOT = UUID.randomUUID();
    static final String IDENTITY = "key:problem-1";
    static final String TWO_OPTIONS = """
            {"options": [{"id": "a", "text": "Keep it"}, {"id": "b", "text": "Change it"}]}""";

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected TransactionTemplate transactions;

    @Autowired
    protected ReviewIntegrationData data;

    @Autowired
    protected AccountRepository accounts;

    @Autowired
    protected MembershipService memberships;

    private final AtomicLong numbers = new AtomicLong(1);

    /** A workspace with the review that each fixture review is copied from. */
    record Place(ReviewIntegrationData.Scenario scenario, UUID baseReview) {
        Workspace workspace() {
            return scenario.workspace();
        }

        long id() {
            return Objects.requireNonNull(workspace().getId());
        }
    }

    /** A problem of a team result, with its result, practice, review and submitted version. */
    record Chosen(UUID problem, UUID result, long practice, UUID review, UUID version, String identity) {}

    Place place;
    long author;
    UUID team;
    UUID thread;

    @BeforeEach
    void setUpDiscussion() {
        databaseTestUtils.cleanDatabase();
        place = place();
        author = account(place, Account.Status.ACTIVE);
        team = team(place, author);
        thread = thread(place, team, teamReview(place, team));
    }

    Place place() {
        var scenario = data.scenario();
        var result = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, Instant.now());
        return new Place(scenario, result.getReviewId());
    }

    long account(Place in, Account.Status status) {
        long id = Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
        memberships.createMembership(in.workspace(), id, WorkspaceRole.MEMBER);
        return id;
    }

    UUID team(Place in, long member) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                in.id(),
                "Cups " + numbers.incrementAndGet());
        addToTeam(in, id, member);
        return id;
    }

    void addToTeam(Place in, UUID teamId, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                in.id(),
                teamId,
                account);
    }

    UUID teamReview(Place in, UUID teamId) {
        return review(in, "TEAM", teamId, "SUBMITTED_VERSION");
    }

    /** A copy of the place's review with this audience, on an item of its own, which no real team item shares. */
    UUID review(Place in, String audience, @Nullable UUID teamId, String versionKind) {
        UUID id = UUID.randomUUID();
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board',"
                        + " nextval('submitted_work_id_seq')) RETURNING id",
                Long.class,
                in.id()));
        copyReview(in, in.baseReview(), id, item, audience, teamId, versionKind);
        return id;
    }

    void copyReview(
            Place in, UUID base, UUID id, long item, String audience, @Nullable UUID teamId, String versionKind) {
        jdbc.update(
                """
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'audience', ?::text, 'audience_team_id', ?::text, 'version_kind', ?::text))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """,
                id.toString(),
                item,
                audience,
                teamId == null ? null : teamId.toString(),
                versionKind,
                base,
                in.id());
    }

    /**
     * A problem of a team result on a submitted version of the team's item, as a team review will seal it: a copy of a
     * personal result with its review and problem, without a person, linked to the team.
     */
    Chosen teamProblem(Place in, UUID teamId, long member) {
        return teamProblem(in, teamId, member, IDENTITY);
    }

    /** As {@link #teamProblem(Place, UUID, long)}, with this problem identity. */
    Chosen teamProblem(Place in, UUID teamId, long member, String identity) {
        return teamProblem(in, teamId, member, identity, true);
    }

    Chosen teamProblem(Place in, UUID teamId, long member, String identity, boolean ended) {
        long teamItem = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.board', now()) RETURNING id",
                Long.class,
                in.id(),
                teamId));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                version,
                in.id(),
                teamItem,
                member);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                in.id(),
                teamItem));
        var base = data.result(
                data.onOtherWork(in.scenario()),
                ResultOutcome.NOT_MET,
                Instant.now(),
                Instant.now(),
                version.toString());
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        UUID problem = UUID.randomUUID();
        copyReview(in, base.getReviewId(), review, item, "TEAM", teamId, "SUBMITTED_VERSION");
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ?
                """, review.toString(), base.getReviewId());
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ?
                """, review.toString(), item, base.getReviewId());
        // A result that was not met needs its problem when the transaction commits.
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                      'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'person_account_id', NULL,
                      'ended_at', CASE WHEN ? THEN r.recorded_at END,
                      'end_reason', CASE WHEN ? THEN 'REPLACED' END))).*
                    FROM result r WHERE r.id = ?
                    """, result.toString(), review.toString(), item, ended, ended, base.getId());
            jdbc.update("""
                    INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p) || jsonb_build_object(
                      'id', ?::text, 'result_id', ?::text, 'identity', ?::text))).*
                    FROM problem p WHERE p.result_id = ?
                    """, problem.toString(), result.toString(), identity, base.getId());
        });
        jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)", result, teamId, in.id());
        return new Chosen(problem, result, base.getPracticeId(), review, version, identity);
    }

    UUID thread(Place in, UUID teamId, UUID review) {
        UUID id = UUID.randomUUID();
        insertThread(id, in, teamId, "REVIEW", review, 0);
        return id;
    }

    void insertThread(UUID id, Place in, UUID teamId, String kind, @Nullable UUID review, long lastSeq) {
        jdbc.update(
                "INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, now())",
                id,
                in.id(),
                teamId,
                kind,
                review,
                lastSeq);
    }

    Map<String, @Nullable Object> message(String kind, int seq) {
        var row = new LinkedHashMap<String, @Nullable Object>();
        row.put("workspace_id", place.id());
        row.put("team_id", team);
        row.put("thread_id", thread);
        row.put("seq", seq);
        row.put("kind", kind);
        return row;
    }

    Map<String, @Nullable Object> member(int seq) {
        return with(with(message("MEMBER", seq), "author_account_id", author), "body", "We keep it");
    }

    Map<String, @Nullable Object> composed(String kind, int seq) {
        var row = with(message(kind, seq), "request_id", UUID.randomUUID());
        return with(with(with(row, "status", "COMPOSED"), "body", "Look at the label"), "body_digest", DIGEST);
    }

    /** The row with a choice for a new problem of the thread's team. */
    Map<String, @Nullable Object> withChoice(Map<String, @Nullable Object> row) {
        return withChoice(row, teamProblem(place, team, author));
    }

    static Map<String, @Nullable Object> withChoice(Map<String, @Nullable Object> row, Chosen problem) {
        var chosen = with(row, "choice_problem_id", problem.problem());
        chosen = with(chosen, "choice_practice_id", problem.practice());
        chosen = with(chosen, "choice_problem_identity", problem.identity());
        return with(chosen, "choice", TWO_OPTIONS);
    }

    static Map<String, @Nullable Object> with(
            Map<String, @Nullable Object> row, String column, @Nullable Object value) {
        var changed = new LinkedHashMap<String, @Nullable Object>(row);
        changed.put(column, value);
        return changed;
    }

    /** Inserts the message. A choice rests on its problem, so its sources go in the same transaction. */
    UUID insert(Map<String, @Nullable Object> row) {
        return Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(row);
            if (row.get("choice_problem_id") instanceof UUID problem && row.get("redacted_at") == null) {
                restOnProblem(id, problem);
            }
            return id;
        }));
    }

    /** The two sources of a choice: its problem and the version that the problem's result read. */
    void restOnProblem(UUID message, UUID problem) {
        String version = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT r.item_version FROM problem p JOIN result r ON r.id = p.result_id WHERE p.id = ?",
                String.class,
                problem));
        insertSource(source(message, 0, "PROBLEM", problem));
        insertSource(source(message, 1, "VERSION", version));
    }

    /** A source of a message of the thread's team. */
    Map<String, @Nullable Object> source(UUID message, int ordinal, String kind, Object target) {
        var row = new LinkedHashMap<String, @Nullable Object>();
        row.put("message_id", message);
        row.put("ordinal", ordinal);
        row.put("workspace_id", place.id());
        row.put("team_id", team);
        row.put("kind", kind);
        row.put("ref_id", target.toString());
        row.put("ref_revision", "1");
        row.put("cited", false);
        return row;
    }

    void insertSource(Map<String, @Nullable Object> row) {
        var columns = String.join(", ", row.keySet());
        var values = String.join(", ", Collections.nCopies(row.size(), "?"));
        jdbc.update(
                "INSERT INTO team_message_source(ref_at, " + columns + ") VALUES (now(), " + values + ")",
                row.values().toArray());
    }

    /** The insert statement itself is refused. The rollback keeps the checks of a commit out of the answer. */
    void assertInsertRefused(Map<String, @Nullable Object> row) {
        assertRefused(() -> transactions.executeWithoutResult(status -> {
            insertRow(row);
            status.setRollbackOnly();
        }));
    }

    /** Inserts the row with SQL; the text values of {@code choice}, {@code revisits} and times are cast. */
    UUID insertRow(Map<String, @Nullable Object> row) {
        UUID id = UUID.randomUUID();
        var columns = new StringBuilder("id, created_at");
        var values = new StringBuilder("?, now()");
        var arguments = new ArrayList<@Nullable Object>();
        arguments.add(id);
        row.forEach((column, value) -> {
            if (value == null) return;
            columns.append(", ").append(column);
            values.append(
                    switch (column) {
                        case "choice", "revisits" -> ", ?::jsonb";
                        case "redacted_at" -> ", ?::timestamptz";
                        default -> ", ?";
                    });
            arguments.add(value);
        });
        jdbc.update("INSERT INTO team_message(" + columns + ") VALUES (" + values + ")", arguments.toArray());
        return id;
    }

    void set(UUID message, String change) {
        jdbc.update("UPDATE team_message SET " + change + " WHERE id = ?", message);
    }

    /** Runs the write in a transaction that carries the redaction function's mark. */
    void marked(Runnable write) {
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT set_config('hephaestus.team_redaction', 'on', true)", String.class);
            write.run();
        });
    }

    void deleting(long account) {
        jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", account);
    }

    void remove(UUID teamId) {
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", teamId);
    }

    Map<String, @Nullable Object> row(UUID message) {
        return jdbc.queryForMap("SELECT * FROM team_message WHERE id = ?", message);
    }

    long threads(UUID teamId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_thread WHERE team_id = ?", Long.class, teamId));
    }

    long count(String column, Object value) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_message WHERE " + column + " = ?", Long.class, value));
    }

    static void assertRefused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    static void assertRefusedLater(CompletableFuture<?> write) {
        assertThatThrownBy(write::join)
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    /** A copy of the review with these columns changed. */
    UUID changedReview(UUID base, String changes) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review,
                  to_jsonb(v) || ?::jsonb || jsonb_build_object('id', ?::text))).*
                FROM review v WHERE v.id = ?
                """, changes, id.toString(), base);
        return id;
    }

    /** Another review of the problem's submitted version, without results. */
    UUID earlierReview(Chosen seen) {
        return changedReview(seen.review(), "{}");
    }

    /** Inserts the sources of one message in one transaction, as a writer does. */
    @SafeVarargs
    final void rest(Map<String, @Nullable Object>... rows) {
        transactions.executeWithoutResult(status -> {
            for (var row : rows) {
                insertSource(row);
            }
        });
    }

    void rest(UUID message, Map<String, UUID> targets) {
        transactions.executeWithoutResult(status -> {
            int ordinal = 0;
            for (var target : targets.entrySet()) {
                insertSource(source(message, ordinal++, target.getKey(), target.getValue()));
            }
        });
    }

    static Map<String, @Nullable Object> anchored(Map<String, @Nullable Object> row) {
        return with(with(row, "anchor_snapshot_id", SNAPSHOT), "anchor_element_id", "cell-1");
    }

    void redact(UUID mentorMessage) {
        marked(() -> set(mentorMessage, "body = NULL, body_digest = NULL, redacted_at = now()"));
    }

    void end(UUID version, String change) {
        jdbc.update("UPDATE team_item_version SET " + change + " WHERE id = ?", version);
    }

    long sources(UUID message) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM team_message_source WHERE message_id = ?", Long.class, message));
    }

    record Reviewed(UUID review, UUID version) {}

    /**
     * A team review of an available submitted version of a board of the team, as a sealed team review reads it. The
     * review routes read a review's content only while its version stands.
     */
    Reviewed availableTeamReview(long submitter) {
        return availableTeamReview(place, team, submitter);
    }

    /** As {@link #availableTeamReview(long)}, for a team of another place. */
    Reviewed availableTeamReview(Place in, UUID teamId, long submitter) {
        long board = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.board', now()) RETURNING id",
                Long.class,
                in.id(),
                teamId));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                version,
                in.id(),
                board,
                submitter);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                in.id(),
                board));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'item_version', ?::text, 'audience', 'TEAM', 'audience_team_id', ?::text,
                  'version_kind', 'SUBMITTED_VERSION'))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, id.toString(), item, version.toString(), teamId.toString(), in.baseReview(), in.id());
        return new Reviewed(id, version);
    }

    /** The answer body with every id replaced, so that two answers differ only in what they say. */
    static String shapeOf(byte[] body) {
        return new String(body, StandardCharsets.UTF_8)
                .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "<id>")
                .replaceAll("\"requestId\":\"[0-9a-f]+\"", "\"requestId\":\"<request>\"");
    }
}
