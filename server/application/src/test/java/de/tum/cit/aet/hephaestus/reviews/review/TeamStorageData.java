package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Project teams, their items and versions, and team results, written with SQL as the project and submission modules
 * and a team review would write them.
 */
@TestComponent
@RequiredArgsConstructor
public class TeamStorageData {
    private final JdbcClient jdbc;
    private final ReviewIntegrationData data;

    /**
     * Turns the workspace's team mentoring on or off, as an admin does. While it is off, the content audience guard
     * lets nobody read a team review, so a test that reads team content turns it on first.
     */
    public void teamMentoring(Workspace workspace, boolean on) {
        jdbc.sql("UPDATE workspace SET team_mentor_enabled = :on WHERE id = :ws")
                .param("on", on)
                .param("ws", id(workspace))
                .update();
    }

    /** A project team of the workspace with these members. */
    public UUID team(Workspace workspace, long... members) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, 'Cups', now())")
                .param("id", id)
                .param("ws", id(workspace))
                .update();
        for (long account : members) {
            jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), :ws, :team, :account, now())")
                    .param("ws", id(workspace))
                    .param("team", id)
                    .param("account", account)
                    .update();
        }
        return id;
    }

    /** Adds the account to the team, joined at {@code joinedAt}: the start of its current membership. */
    public void join(Workspace workspace, UUID team, long account, Instant joinedAt) {
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), :ws, :team, :account, :joined)")
                .param("ws", id(workspace))
                .param("team", team)
                .param("account", account)
                .param("joined", Timestamp.from(joinedAt))
                .update();
    }

    public long teamItem(Workspace workspace, UUID team, String kind) {
        return jdbc.sql(
                        "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (:ws, :team, :kind, now())"
                                + " RETURNING id")
                .param("ws", id(workspace))
                .param("team", team)
                .param("kind", kind)
                .query(Long.class)
                .single();
    }

    /** The Practice Review item of a team item: its kind and the team item's id as its source (#5464). */
    public long item(Workspace workspace, String kind, long teamItem) {
        return jdbc.sql("INSERT INTO item(workspace_id, kind, source_id) VALUES (:ws, :kind, :source) RETURNING id")
                .param("ws", id(workspace))
                .param("kind", kind)
                .param("source", teamItem)
                .query(Long.class)
                .single();
    }

    /** An available version of the team item that expires in 30 days. */
    public UUID version(Workspace workspace, long teamItem, long account) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (:id, :ws, :item, (SELECT count(*) + 1 FROM"
                        + " team_item_version WHERE item_id = :item AND workspace_id = :ws), :account, now(),"
                        + " gen_random_uuid(), 'AVAILABLE', now() + interval '30 days', 'Cup return')")
                .param("id", id)
                .param("ws", id(workspace))
                .param("item", teamItem)
                .param("account", account)
                .update();
        return id;
    }

    /** A version with the board and its supporting notes, each with a cited element labelled "Cups". */
    @Transactional
    public CapturedBoard capturedBoard(Workspace workspace, long teamItem, long account) {
        return capturedBoard(workspace, teamItem, account, "Cups");
    }

    /** The same, each element with {@code label}: submitted content never changes, so it is set here. */
    @Transactional
    public CapturedBoard capturedBoard(Workspace workspace, long teamItem, long account, String label) {
        UUID version = version(workspace, teamItem, account);
        UUID board = snapshot(workspace, version, "board", "MAIN", "sticky", label);
        UUID notes = snapshot(workspace, version, "notes", "SUPPORTING", "note", label);
        return new CapturedBoard(version, board, notes);
    }

    public record CapturedBoard(UUID versionId, UUID boardSnapshotId, UUID notesSnapshotId) {}

    private UUID snapshot(Workspace workspace, UUID version, String key, String role, String elementId, String label) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,
                  media_type, content_sha256, source_how, limitations)
                VALUES (:id, :ws, :version, :key, :role, 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',
                  encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]')
                """)
                .param("id", id)
                .param("ws", id(workspace))
                .param("version", version)
                .param("key", key)
                .param("role", role)
                .update();
        jdbc.sql("""
                INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, text,
                  first_line, last_line)
                VALUES (gen_random_uuid(), :ws, :snapshot, :element, 'note', :label, 'Return the cups', 1, 1)
                """)
                .param("ws", id(workspace))
                .param("label", label)
                .param("snapshot", id)
                .param("element", elementId)
                .update();
        return id;
    }

    /**
     * A result with no problem on {@code itemId} at {@code itemVersion}, from a review with this audience: a copy of a
     * personal result of the scenario, its review, its pinned practice and its frozen assignment. The copy is ended, so
     * several copies on one item and practice are not current at once; a link does not depend on it.
     */
    public UUID result(
            ReviewIntegrationData.Scenario scenario,
            String audience,
            @Nullable UUID audienceTeam,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person) {
        return result(scenario, audience, audienceTeam, versionKind, itemId, itemVersion, person, Instant.now());
    }

    /** The same, recorded at {@code recordedAt}: its seal. */
    public UUID result(
            ReviewIntegrationData.Scenario scenario,
            String audience,
            @Nullable UUID audienceTeam,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person,
            Instant recordedAt) {
        return copy(
                scenario,
                ResultOutcome.DOES_NOT_APPLY,
                audience,
                audienceTeam,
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
            ReviewIntegrationData.Scenario scenario, UUID team, long item, UUID version, Instant at, String evidence) {
        return copy(
                scenario,
                ResultOutcome.MET,
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                item,
                version.toString(),
                null,
                at,
                false,
                evidence,
                null);
    }

    /** A submitted version's observation that is not met, whose only citations are on its one problem. */
    @Transactional
    public UUID resultWithProblemCitations(
            ReviewIntegrationData.Scenario scenario,
            UUID team,
            long item,
            UUID version,
            Instant at,
            String problemCitations) {
        return copy(
                scenario,
                ResultOutcome.NOT_MET,
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                item,
                version.toString(),
                null,
                at,
                false,
                "{\"citations\":[]}",
                problemCitations);
    }

    /**
     * The observation of a private review of the captured {@code version}: not met, about nobody, with its citations on
     * its one problem. The review's requester is the scenario's account.
     */
    @Transactional
    public UUID privateResultWithProblem(
            ReviewIntegrationData.Scenario scenario, long item, UUID version, Instant at, String problemCitations) {
        return copy(
                scenario,
                ResultOutcome.NOT_MET,
                "PERSONAL",
                null,
                "SUBMITTED_VERSION",
                item,
                version.toString(),
                null,
                at,
                false,
                "{\"citations\":[]}",
                problemCitations);
    }

    /** A team review's result on {@code itemVersion} whose review is still running: it has no seal and no close. */
    public UUID openResult(ReviewIntegrationData.Scenario scenario, UUID team, long itemId, String itemVersion) {
        return copy(
                scenario,
                ResultOutcome.DOES_NOT_APPLY,
                "TEAM",
                team,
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
            String audience,
            @Nullable UUID audienceTeam,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person,
            Instant recordedAt) {
        return copy(
                scenario,
                ResultOutcome.NOT_MET,
                audience,
                audienceTeam,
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
            String audience,
            @Nullable UUID audienceTeam,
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
                  'audience_team_id', CAST(:team AS text), 'version_kind', CAST(:kind AS text)%s))).*
                FROM review v WHERE v.id = :base AND v.workspace_id = :ws
                """.formatted(running))
                .param("review", review.toString())
                .param("item", itemId)
                .param("audience", audience)
                .param("team", audienceTeam == null ? null : audienceTeam.toString())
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
                    'state', 'LISTED', 'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL,
                    'staged_attempt', NULL))).*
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

    /** Links a result to the team whose review observed it. */
    public void link(Workspace workspace, UUID result, UUID team) {
        jdbc.sql("INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (:result, :team, :ws)")
                .param("result", result)
                .param("team", team)
                .param("ws", id(workspace))
                .update();
    }

    /** The text of every guidance revision that {@link #revision} writes. */
    public static final String GUIDANCE = "Name who returns the cups.";

    /** A current team guidance entry of the team on the practice. */
    public UUID advice(Workspace workspace, UUID team, long practice) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_advice(id, workspace_id, team_id, practice_id, state, version, created_at)"
                        + " VALUES (:id, :ws, :team, :practice, 'CURRENT', 0, now())")
                .param("id", id)
                .param("ws", id(workspace))
                .param("team", team)
                .param("practice", practice)
                .update();
        return id;
    }

    /** The next revision of the entry, with the text {@link #GUIDANCE}. */
    public UUID revision(Workspace workspace, UUID team, UUID advice) {
        return revision(workspace, team, advice, Instant.now());
    }

    /** The next revision of the entry, written at {@code writtenAt}; it becomes the entry's latest. */
    public UUID revision(Workspace workspace, UUID team, UUID advice, Instant writtenAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_advice_revision(id, workspace_id, team_id, advice_id, number, text, review_id,"
                        + " cited_count, source_count, written_at) VALUES (:id, :ws, :team, :advice, (SELECT count(*)"
                        + " + 1 FROM team_advice_revision WHERE advice_id = :advice), :text, gen_random_uuid(), 1, 1,"
                        + " :written)")
                .param("id", id)
                .param("ws", id(workspace))
                .param("team", team)
                .param("advice", advice)
                .param("text", GUIDANCE)
                .param("written", Timestamp.from(writtenAt))
                .update();
        jdbc.sql("UPDATE team_advice SET latest_revision = (SELECT max(number) FROM team_advice_revision"
                        + " WHERE advice_id = :advice), version = version + 1 WHERE id = :advice")
                .param("advice", advice)
                .update();
        return id;
    }

    /** A cited source of the revision: the linked team result and the version that it observed. */
    public void source(
            Workspace workspace, UUID team, UUID revision, UUID result, @Nullable UUID problem, UUID version) {
        jdbc.sql("INSERT INTO team_advice_source(id, workspace_id, team_id, revision_id, result_id, problem_id,"
                        + " version_id, cited, ordinal) VALUES (gen_random_uuid(), :ws, :team, :revision, :result,"
                        + " :problem, :version, true, 0)")
                .param("ws", id(workspace))
                .param("team", team)
                .param("revision", revision)
                .param("result", result)
                .param("problem", problem)
                .param("version", version)
                .update();
    }

    /** A decision that the revision read. */
    public void decisionSource(Workspace workspace, UUID team, UUID revision, UUID decision) {
        jdbc.sql("INSERT INTO team_advice_decision_source(id, workspace_id, team_id, revision_id, decision_id)"
                        + " VALUES (gen_random_uuid(), :ws, :team, :revision, :decision)")
                .param("ws", id(workspace))
                .param("team", team)
                .param("revision", revision)
                .param("decision", decision)
                .update();
    }

    /** An open first decision of the team about one problem of the version. */
    public UUID decision(Workspace workspace, UUID team, UUID version, long practice, long decidedBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id,"
                        + " problem_identity, state, decided_by, decided_at) VALUES (:id, :ws, :team, :id, :version,"
                        + " :practice, 'key:a', 'OPEN', :by, now())")
                .param("id", id)
                .param("ws", id(workspace))
                .param("team", team)
                .param("version", version)
                .param("practice", practice)
                .param("by", decidedBy)
                .update();
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
