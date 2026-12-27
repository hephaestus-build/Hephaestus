package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.LoginProviderRows;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Additional rows of one person, linked to the integration scenario's real account, workspace and review. */
final class PersonErasureAllStoresFixture {
    static final String CANARY = "person-all-stores-canary";
    private static final String TEAM_DOCUMENT = "team-document-words";
    static final String OTHER_AUTHORS_MESSAGE = "A message that another author wrote";
    private static final Set<String> OWNER_READ = Set.of(
            "comment_placement",
            "account_export",
            "reply_coverage",
            "card_command",
            "resource_reader",
            "captured_work",
            "captured_version");
    private final JdbcTemplate jdbc;
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final SchemaRowSeeder rows;
    private final long generatedIdBase;
    private final List<SeededRow> seeded = new ArrayList<>();
    private final List<String> insertedSingletons = new ArrayList<>();

    record Subject(
            long account,
            long user,
            long provider,
            long workspace,
            UUID review,
            UUID job,
            UUID result,
            UUID feedback) {}

    private record SeededRow(String table, Map<String, Object> keys) {}

    PersonErasureAllStoresFixture(JdbcTemplate jdbc) {
        this(jdbc, 996100L);
    }

    PersonErasureAllStoresFixture(JdbcTemplate jdbc, long generatedIdBase) {
        this.jdbc = jdbc;
        this.generatedIdBase = generatedIdBase;
        rows = new SchemaRowSeeder(jdbc);
    }

    void seed(Subject person) {
        long account = person.account();
        long workspace = person.workspace();
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp later = Timestamp.from(Instant.now().plusSeconds(86400));
        row("auth_rate_limit_bucket", "id", "login:acct:" + account + ":1");
        row(
                "identity_restriction",
                "provider_id",
                person.provider(),
                "provider_user_key",
                "42",
                "provider_team_id",
                "",
                "kind",
                "HIDE_PUBLIC");
        row(
                "person_data_request",
                "administrator_account_id",
                account,
                "state",
                "PREVIEW",
                "scope_json",
                "{\"accountId\":" + account + ",\"identities\":[]}",
                "completed_json",
                "{\"prior-store\":{\"count\":1,\"completedAt\":\"2026-01-01T00:00:00Z\",\"administratorAccountId\":"
                        + account + "}}");
        row("passkey_credential", "id", CANARY, "account_id", account, "record_json", CANARY);
        row("passkey_challenge", "account_id", account, "purpose", "REGISTER", "options_json", CANARY);
        row("passkey_recovery_code", "hash", "a".repeat(64), "account_id", account);
        row("account_feature", "account_id", account, "flag", CANARY);
        row("account_public_activity_hidden_by_default", "account_id", account);
        row(
                "consent_decision",
                "id",
                996010L,
                "account_id",
                account,
                "purpose",
                "RESEARCH_PARTICIPATION",
                "mechanism",
                "ACCOUNT_SETTINGS",
                "granted",
                true);
        row(
                "auth_event",
                "id",
                996011L,
                "account_id",
                account,
                "acting_account_id",
                account,
                "viewed_account_id",
                account,
                "viewed_actor_id",
                person.user(),
                "event_type",
                "LOGIN",
                "result",
                "SUCCESS",
                "user_agent",
                CANARY,
                "details",
                CANARY);
        row(
                "config_audit_event",
                "id",
                996012L,
                "workspace_id",
                workspace,
                "actor_kind",
                "USER",
                "actor_account_id",
                account,
                "entity_type",
                "WORKSPACE_ROLE",
                "entity_id",
                Long.toString(account),
                "action",
                "UPDATED",
                "changed_keys",
                new String[] {"role"},
                "old_value",
                CANARY,
                "new_value",
                CANARY);
        singletonAttribution("silent_mode", "changed_by_account_id", account);
        jdbc.update("UPDATE silent_mode SET reason=? WHERE id=1", CANARY);
        row(
                "event_publication",
                "event_type",
                "test.PersonEvent",
                "listener_id",
                CANARY,
                "serialized_event",
                "{\"accountId\":" + account + ",\"text\":\"" + CANARY + "\"}");
        row(
                "account_export",
                "account_id",
                account,
                "status",
                "READY",
                "payload",
                CANARY.getBytes(StandardCharsets.UTF_8));
        row(
                "support_share",
                "account_id",
                account,
                "recipient_account_id",
                account,
                "workspace_id",
                workspace,
                "turn_id",
                UUID.randomUUID(),
                "created_at",
                now,
                "expires_at",
                later);
        row("notification_subscription", "account_id", account, "kind", "WORKSPACE_ALERTS", "enabled", true);
        UUID report = UUID.randomUUID();
        row(
                "product_feedback",
                "id",
                report,
                "account_id",
                account,
                "workspace_id",
                workspace,
                "kind",
                "BUG",
                "message",
                CANARY,
                "page_path",
                CANARY,
                "app_version",
                "test-release",
                "resolved_by_account_id",
                account);
        row("product_feedback_consent", "account_id", account, "allow_public", false, "mention", false);
        row("product_feedback_filing", "feedback_id", report, "state", "DRAFT_QUEUED");
        singletonAttribution("product_feedback_destination", "updated_by_account_id", account);
        singletonAttribution("instance_llm_settings", "updated_by_account_id", account);
        UUID disclosure = UUID.randomUUID();
        row(
                "research_disclosure",
                "id",
                disclosure,
                "workspace_id",
                workspace,
                "created_by_account_id",
                account,
                "content_sha256",
                "a".repeat(64),
                "purpose",
                "RESEARCH_PARTICIPATION",
                "schema_name",
                "hephaestus.research-dataset",
                "schema_version",
                1,
                "created_at",
                now,
                "window_from",
                Timestamp.from(Instant.now().minusSeconds(86400)),
                "window_to",
                now,
                "cutoff_at",
                now,
                "use_until",
                later);
        row(
                "research_disclosure_subject",
                "disclosure_id",
                disclosure,
                "workspace_id",
                workspace,
                "account_id",
                account,
                "grant_decision_id",
                996010L,
                "participant_key",
                "p_" + "a".repeat(26));
        row(
                "slack_monitored_channel",
                "workspace_id",
                workspace,
                "slack_team_id",
                "T1",
                "slack_channel_id",
                "C1",
                "channel_name",
                "shared-channel");
        row("slack_participant_consent", "workspace_id", workspace, "slack_user_id", "UTARGET");
        row(
                "slack_channel_consent_event",
                "workspace_id",
                workspace,
                "slack_channel_id",
                "C1",
                "to_state",
                "ACTIVE",
                "actor_account_id",
                account,
                "reason",
                CANARY);
        long connection = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM connection WHERE workspace_id=? AND kind='SLACK'", Long.class, workspace));
        row(
                "slack_personal_context_grant",
                "workspace_id",
                workspace,
                "account_id",
                account,
                "connection_id",
                connection,
                "team_id",
                "T1",
                "slack_user_id",
                "UTARGET",
                "generation",
                1,
                "terms_version",
                1,
                "granted_at",
                now);
        row(
                "connection_audit",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "actor_account_id",
                account,
                "actor_kind",
                "USER",
                "actor_ref",
                CANARY,
                "detail",
                CANARY);
        row(
                "sync_job",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "kind",
                "SLACK",
                "type",
                "RECONCILIATION",
                "trigger_source",
                "MANUAL",
                "triggered_by_account_id",
                account,
                "progress",
                "{\"text\":\"" + CANARY + "\"}",
                "error_summary",
                CANARY);
        row(
                "provider_event",
                "workspace_id",
                workspace,
                "provider",
                "github",
                "subject",
                "github.acme.app.push",
                "scope_key",
                workspace + ":github.acme.app",
                "payload",
                "{}".getBytes(StandardCharsets.UTF_8),
                "state",
                "DEAD",
                "ended_at",
                Timestamp.from(Instant.now()),
                "error_class",
                "Failure",
                "replayed_by",
                account);
        row(
                "activity_event",
                "workspace_id",
                workspace,
                "actor_id",
                person.user(),
                "event_key",
                CANARY,
                "event_type",
                "PULL_REQUEST_OPENED");
        row("activity_automation", "workspace_id", workspace, "user_id", person.user());
        row(
                "review_batch",
                "workspace_id",
                workspace,
                "kind",
                "chat.thread",
                "from_at",
                now,
                "to_at",
                later,
                "requested_by_account_id",
                account,
                "confirmed_by_account_id",
                account);
        row(
                "review_schedule",
                "workspace_id",
                workspace,
                "kind",
                "chat.thread",
                "lookback_days",
                1,
                "next_run_at",
                later,
                "created_by_account_id",
                account);
        jdbc.update(
                "UPDATE review SET requested_by_id=? WHERE id=? AND workspace_id=?",
                account,
                person.review(),
                workspace);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id FROM result WHERE id=? AND workspace_id=?", Long.class, person.result(), workspace));
        var event = UUID.randomUUID();
        row(
                "item_event",
                "id",
                event,
                "workspace_id",
                workspace,
                "item_id",
                item,
                "name",
                "chat.thread.completed",
                "found_by",
                "REQUEST",
                "item_version",
                "v1",
                "actor_user_id",
                person.user(),
                "requested_by_id",
                account,
                "evidence",
                "{\"participants\":[{\"userId\":" + person.user() + "}],\"text\":\"" + CANARY + "\"}");
        OccasionHistory.decide(event, "STARTED", null, null);
        row(
                "llm_usage_event",
                "workspace_id",
                workspace,
                "job_type",
                "PRACTICE_REVIEW",
                "source_type",
                "REVIEW_JOB",
                "source_id",
                person.job(),
                "review_id",
                person.review(),
                "model",
                "test-model",
                "model_kind",
                "CHAT",
                "funding_source",
                "INSTANCE",
                "pricing_state",
                "UNPRICED",
                "usage_provenance",
                "PROXY");
        row(
                "result_mark",
                "workspace_id",
                workspace,
                "result_id",
                person.result(),
                "kind",
                "INCORRECT",
                "reason",
                CANARY,
                "created_by_id",
                account,
                "created_at",
                now,
                "removed_by_id",
                account,
                "removed_at",
                later,
                "removal_reason",
                CANARY);
        row("feedback_response", "workspace_id", workspace, "feedback_id", person.feedback(), "comment", CANARY);
        row(
                "card_command",
                "operation_id",
                UUID.randomUUID(),
                "workspace_id",
                workspace,
                "feedback_id",
                person.feedback(),
                "copy_feedback_id",
                person.feedback(),
                "command",
                "WITHDRAW",
                "state",
                "ENDED",
                "confirmed_at",
                now,
                "settled_at",
                now);
        UUID problemId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM problem WHERE result_id=? AND workspace_id=?", UUID.class, person.result(), workspace));
        seeded.add(new SeededRow("problem", Map.of("id", problemId)));
        // The capture of the person's review copied the person's own words: a copied identity of its review item.
        Long copiedIdentity = jdbc.queryForObject("""
                INSERT INTO review_item_copied_identity (workspace_id, review_id, practice_id, item_id, provider_type,
                    provider_origin, subject, team_id)
                SELECT m.workspace_id, m.review_id, m.practice_id, m.item_id, p.type, p.server_url, i.provider_user_key,
                    NULL
                FROM review_item m, identity i JOIN identity_provider p ON p.id=i.provider_id
                WHERE m.review_id=(SELECT review_id FROM result WHERE id=? AND workspace_id=?) AND m.workspace_id=?
                  AND i.account_id=? AND p.type IN ('GITHUB','GITLAB')
                ORDER BY m.practice_id, m.item_id, i.id LIMIT 1
                RETURNING id
                """, Long.class, person.result(), workspace, workspace, account);
        seeded.add(new SeededRow("review_item_copied_identity", Map.of("id", Objects.requireNonNull(copiedIdentity))));
        Long feedbackCopiedIdentity = jdbc.queryForObject("""
                INSERT INTO feedback_copied_identity (workspace_id, feedback_id, provider_type, provider_origin, subject,
                    team_id)
                SELECT f.workspace_id, f.id, p.type, p.server_url, i.provider_user_key, NULL
                FROM feedback f, identity i JOIN identity_provider p ON p.id=i.provider_id
                WHERE f.id=? AND f.workspace_id=? AND i.account_id=? AND p.type IN ('GITHUB','GITLAB')
                ORDER BY i.id LIMIT 1
                RETURNING id
                """, Long.class, person.feedback(), workspace, account);
        seeded.add(new SeededRow(
                "feedback_copied_identity", Map.of("id", Objects.requireNonNull(feedbackCopiedIdentity))));
        // Lineage compares two results of the person: an ended copy of the subject's result stands for the earlier one.
        // A review admits one claim per practice, item and developer, so the earlier result has a review of its own.
        UUID priorReview = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v)
                  || jsonb_build_object('id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL))).*
                FROM review v WHERE v.id=(SELECT review_id FROM result WHERE id=? AND workspace_id=?)
                """, priorReview.toString(), person.result(), workspace);
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id=(SELECT review_id FROM result WHERE id=? AND workspace_id=?)
                """, priorReview.toString(), person.result(), workspace);
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'state', 'LISTED', 'result_id', NULL, 'job_id', NULL,
                    'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id=(SELECT review_id FROM result WHERE id=? AND workspace_id=?)
                """, priorReview.toString(), person.result(), workspace);
        // One statement: a judged result must hold its problem when the statement ends.
        UUID priorResult = UUID.randomUUID();
        UUID priorProblem = UUID.randomUUID();
        jdbc.update(
                """
                WITH copied AS (
                  INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                    || jsonb_build_object('id', ?::text, 'review_id', ?::text, 'ended_at', r.recorded_at,
                      'end_reason', 'REPLACED'))).*
                  FROM result r WHERE r.id=? AND r.workspace_id=? RETURNING id)
                INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p)
                  || jsonb_build_object('id', ?::text, 'result_id', (SELECT id FROM copied)::text))).*
                FROM problem p WHERE p.result_id=? AND p.workspace_id=?
                """,
                priorResult.toString(),
                priorReview.toString(),
                person.result(),
                workspace,
                priorProblem.toString(),
                person.result(),
                workspace);
        seeded.add(new SeededRow("review", Map.of("id", priorReview)));
        seeded.add(new SeededRow("result", Map.of("id", priorResult)));
        seeded.add(new SeededRow("problem", Map.of("id", priorProblem)));
        seedMigratedResult(person);
        row(
                "problem_lineage",
                "workspace_id",
                workspace,
                "result_id",
                person.result(),
                "prior_result_id",
                priorResult,
                "problem_id",
                problemId,
                "prior_problem_id",
                priorProblem,
                "comparison",
                "UNCHANGED",
                "recorded_at",
                Timestamp.from(Instant.now()));
        row(
                "text_source",
                "workspace_id",
                workspace,
                "feedback_id",
                person.feedback(),
                "result_id",
                person.result(),
                "problem_id",
                problemId,
                "person_account_id",
                account,
                "ordinal",
                1);
        long practice = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM result WHERE id=? AND workspace_id=?",
                Long.class,
                person.result(),
                workspace));
        seedTeamMessage(person);
        seedTeamGuidance(person, practice, now);
        seedPrivateReview(person, practice, now, later);
        seedProjectTeam(person, now, later);
        seedGrowthPoint(person);
        seedHostPairing(person);
        seedMentor(person);
        seedMentorCheckIn(person);
        seedMentoringPlanPerson(person);
        seedMentorContactSettings(person);
        // A thread resolution goes with the person's copy on the work.
        UUID copyId = jdbc
                .query(
                        "SELECT id FROM feedback_copy WHERE feedback_id=? AND workspace_id=? ORDER BY position LIMIT 1",
                        (rows, index) -> Objects.requireNonNull(rows.getObject(1, UUID.class)),
                        person.feedback(),
                        workspace)
                .stream()
                .findFirst()
                .orElse(null);
        if (copyId == null) {
            copyId = UUID.randomUUID();
            row(
                    "feedback_copy",
                    "id",
                    copyId,
                    "workspace_id",
                    workspace,
                    "feedback_id",
                    person.feedback(),
                    "kind",
                    "SUMMARY",
                    "position",
                    0,
                    "created_at",
                    Timestamp.from(Instant.now()));
            row(
                    "comment_placement",
                    "workspace_id",
                    workspace,
                    "copy_id",
                    copyId,
                    "owner_id",
                    person.feedback(),
                    "wanted",
                    "PRESENT",
                    "seen",
                    "NOTHING",
                    "state",
                    "PLANNED");
        }
        UUID resolutionId = UUID.randomUUID();
        row(
                "feedback_thread_resolution",
                "id",
                resolutionId,
                "workspace_id",
                workspace,
                "item_id",
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT item_id FROM result WHERE id=? AND workspace_id=?",
                        Long.class,
                        person.result(),
                        workspace)),
                "thread_ref",
                "thread-" + copyId,
                "copy_id",
                copyId,
                "changed_at",
                Timestamp.from(Instant.now()));
        row(
                "thread_message",
                "id",
                resolutionId,
                "workspace_id",
                workspace,
                "wanted",
                true,
                "seen",
                true,
                "generation",
                1,
                "resolve_written",
                false);
        // A resolution written with the person's own provider account, as a personal token does: only its actor goes.
        jdbc.query(
                        "SELECT i.provider_user_key,p.type FROM identity i JOIN identity_provider p ON p.id=i.provider_id"
                                + " WHERE i.account_id=? AND p.type IN ('GITHUB','GITLAB') ORDER BY i.id LIMIT 1",
                        (rows, index) -> new String[] {rows.getString(1), rows.getString(2)},
                        account)
                .forEach(identity -> {
                    UUID actorThread = UUID.randomUUID();
                    row(
                            "feedback_thread_resolution",
                            "id",
                            actorThread,
                            "workspace_id",
                            workspace,
                            "item_id",
                            Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT item_id FROM result WHERE id=? AND workspace_id=?",
                                    Long.class,
                                    person.result(),
                                    workspace)),
                            "thread_ref",
                            "thread-actor-" + account,
                            "copy_id",
                            copyIdOf(person.feedback(), workspace),
                            "changed_at",
                            Timestamp.from(Instant.now()));
                    row(
                            "thread_message",
                            "id",
                            actorThread,
                            "workspace_id",
                            workspace,
                            "wanted",
                            true,
                            "seen",
                            true,
                            "generation",
                            1,
                            "actor",
                            identity[0],
                            "provider",
                            identity[1],
                            "reopens",
                            true,
                            "resolve_written",
                            true);
                });
        row(
                "feedback_decision",
                "workspace_id",
                workspace,
                "feedback_id",
                person.feedback(),
                "actor_account_id",
                account,
                "action",
                "WITHDRAW",
                "reason",
                CANARY,
                "note",
                CANARY);
    }

    /** A review for the team, of the work that the person's own review read. */
    private UUID teamReview(Subject person, UUID team) {
        UUID review = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'origin', 'REQUEST', 'event_id', NULL, 'batch_id', NULL, 'requested_by_id', NULL,
                  'request_key', NULL, 'request_digest', NULL, 'audience', 'TEAM', 'audience_team_id', ?::text,
                  'version_kind', 'ITEM_REVISION'))).*
                FROM review v WHERE v.id = ?
                """, review.toString(), team.toString(), person.review());
        return review;
    }

    /** The person's own words in their team's discussion of a review. */
    private void seedTeamMessage(Subject person) {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                person.workspace());
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                person.workspace(),
                team,
                person.account());
        UUID review = teamReview(person, team);
        UUID thread = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)"
                        + " VALUES (?, ?, ?, 'REVIEW', ?, 1, now())",
                thread,
                person.workspace(),
                team,
                review);
        row(
                "team_message",
                "workspace_id",
                person.workspace(),
                "team_id",
                team,
                "thread_id",
                thread,
                "seq",
                1L,
                "kind",
                "MEMBER",
                "author_account_id",
                person.account(),
                "body",
                CANARY + " team words",
                "created_at",
                Timestamp.from(Instant.now()));
    }

    /**
     * A board that the person captured for a private review, and that review with its result: a copy of the person's
     * review that names the captured version. The result names no person, so only the review's requester finds it.
     */
    private void seedPrivateReview(Subject person, long practice, Timestamp now, Timestamp later) {
        long workspace = person.workspace();
        long work = Objects.requireNonNull(
                owner.queryForObject("SELECT nextval('public.submitted_work_id_seq')", Long.class));
        row(
                "captured_work",
                "id",
                work,
                "workspace_id",
                workspace,
                "account_id",
                person.account(),
                "kind",
                "design.board",
                "source_key",
                UUID.randomUUID(),
                "created_at",
                now);
        UUID version = UUID.randomUUID();
        row(
                "captured_version",
                "id",
                version,
                "workspace_id",
                workspace,
                "account_id",
                person.account(),
                "work_id",
                work,
                "sequence_number",
                1,
                "request_key",
                UUID.randomUUID(),
                "title",
                CANARY,
                "content",
                CANARY.getBytes(StandardCharsets.UTF_8),
                "content_sha256",
                "a".repeat(64),
                "normalizer_id",
                "figma-selection",
                "normalizer_version",
                1,
                "extent",
                "WHOLE_PAGE",
                "captured_at",
                now,
                "expires_at",
                later);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'design.board', ?) RETURNING id",
                Long.class,
                workspace,
                work));
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'origin', 'REQUEST', 'event_id', NULL, 'batch_id', NULL, 'request_key', NULL,
                  'request_digest', NULL, 'requested_by_id', ?::bigint, 'item_id', ?::bigint, 'item_version', ?::text,
                  'audience', 'PERSONAL', 'audience_team_id', NULL, 'version_kind', 'SUBMITTED_VERSION'))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, review.toString(), person.account(), item, version.toString(), person.review(), workspace);
        seeded.add(new SeededRow("review", Map.of("id", review)));
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ? AND p.practice_id = ?
                """, review.toString(), person.review(), workspace, practice);
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'item_version', ?::text, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL,
                    'detail', '{}'::jsonb))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ? AND m.practice_id = ?
                """, review.toString(), item, version.toString(), person.review(), workspace, practice);
        jdbc.update(
                """
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                  'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'item_version', ?::text,
                  'person_account_id', NULL, 'outcome', 'MET', 'severity', NULL, 'summary', ?::text, 'explanation', NULL,
                  'evidence', NULL, 'example', NULL))).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """,
                result.toString(),
                review.toString(),
                item,
                version.toString(),
                CANARY,
                person.result(),
                workspace);
        seeded.add(new SeededRow("result", Map.of("id", result)));
    }

    /**
     * A project team's guidance that rests on a version the person submitted: the team, its board and the version, a
     * team review's result on it (a copy of the person's review and result, without the person, the requester or the
     * words), its link to the team, and the guidance with a source on it.
     */
    private void seedTeamGuidance(Subject person, long practice, Timestamp now) {
        long workspace = person.workspace();
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace,
                team,
                person.account());
        long board = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                team));
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                workspace,
                board));
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                version,
                workspace,
                board,
                person.account());
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'requested_by_id', NULL,
                  'item_id', ?::bigint, 'item_version', ?::text, 'audience', 'TEAM', 'audience_team_id', ?::text,
                  'version_kind', 'SUBMITTED_VERSION'))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, review.toString(), item, version.toString(), team.toString(), person.review(), workspace);
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ? AND p.practice_id = ?
                """, review.toString(), person.review(), workspace, practice);
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'item_version', ?::text, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL,
                    'detail', '{}'::jsonb))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ? AND m.practice_id = ?
                """, review.toString(), item, version.toString(), person.review(), workspace, practice);
        jdbc.update("""
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                  'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'item_version', ?::text,
                  'person_account_id', NULL, 'outcome', 'MET', 'severity', NULL, 'summary', NULL, 'explanation', NULL,
                  'evidence', NULL, 'example', NULL,
                  'ended_at', r.recorded_at, 'end_reason', 'REPLACED'))).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """, result.toString(), review.toString(), item, version.toString(), person.result(), workspace);
        jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)", result, team, workspace);
        UUID advice = UUID.randomUUID();
        UUID revision = UUID.randomUUID();
        row(
                "team_advice",
                "id",
                advice,
                "workspace_id",
                workspace,
                "team_id",
                team,
                "practice_id",
                practice,
                "state",
                "CURRENT",
                "version",
                1L,
                "latest_revision",
                1,
                "created_at",
                now);
        row(
                "team_advice_revision",
                "id",
                revision,
                "workspace_id",
                workspace,
                "team_id",
                team,
                "advice_id",
                advice,
                "number",
                1,
                "text",
                CANARY + " team guidance",
                "review_id",
                review,
                "cited_count",
                1,
                "source_count",
                1,
                "written_at",
                now);
        row(
                "team_advice_source",
                "workspace_id",
                workspace,
                "team_id",
                team,
                "revision_id",
                revision,
                "result_id",
                result,
                "version_id",
                version,
                "cited",
                true,
                "ordinal",
                0);
    }

    /**
     * A project team that the person is in, and a decision that the person recorded about a version that they
     * submitted. The decision stays after an erasure, so its note holds no canary.
     */
    private void seedProjectTeam(Subject person, Timestamp now, Timestamp later) {
        long workspace = person.workspace();
        UUID team = UUID.randomUUID();
        row("project_team", "id", team, "workspace_id", workspace, "name", "Cups", "created_at", now);
        row(
                "project_team_member",
                "workspace_id",
                workspace,
                "team_id",
                team,
                "account_id",
                person.account(),
                "joined_at",
                now);
        String registrationId = "team-erasure-" + UUID.randomUUID();
        LoginProviderRows.insertDisabled(jdbc, registrationId);
        row(
                "project_team_placement",
                "workspace_id",
                workspace,
                "team_id",
                team,
                "provider_registration_id",
                registrationId,
                "identifier",
                CANARY,
                "created_at",
                now,
                "applied_at",
                now,
                "applied_account_id",
                person.account());
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                team));
        UUID version = UUID.randomUUID();
        // Content arrives only in the transaction of its version.
        new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())))
                .executeWithoutResult(status -> seedSubmittedVersion(person, item, version, now, later));
        long practice = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM result WHERE id = ? AND workspace_id = ?",
                Long.class,
                person.result(),
                workspace));
        UUID decision = UUID.randomUUID();
        row(
                "team_decision",
                "id",
                decision,
                "workspace_id",
                workspace,
                "team_id",
                team,
                "root_id",
                decision,
                "version_id",
                version,
                "practice_id",
                practice,
                "problem_identity",
                "p",
                "state",
                "OPEN",
                "note",
                "We keep it",
                "decided_by",
                person.account(),
                "decided_at",
                now);
        row(
                "team_join_block",
                "id",
                UUID.randomUUID(),
                "workspace_id",
                workspace,
                "account_id",
                person.account(),
                "team_id",
                team,
                "blocked_at",
                now);
    }

    /**
     * A version that the person submitted, with its title, one snapshot, one element and the person's note. The work is
     * the team's and stays after the erasure, so only the note holds the canary.
     */
    private void seedSubmittedVersion(Subject person, long item, UUID version, Timestamp now, Timestamp later) {
        long workspace = person.workspace();
        row(
                "team_item_version",
                "id",
                version,
                "workspace_id",
                workspace,
                "item_id",
                item,
                "sequence_number",
                1,
                "submitted_by",
                person.account(),
                "submitted_at",
                now,
                "request_key",
                UUID.randomUUID(),
                "state",
                "AVAILABLE",
                "title",
                "Cup return",
                "expires_at",
                later);
        UUID snapshot = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,"
                        + " media_type, content_sha256, source_how, limitations) VALUES (?, ?, ?, 'board', 'MAIN',"
                        + " 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',"
                        + " encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]')",
                snapshot,
                workspace,
                version);
        seeded.add(new SeededRow("team_snapshot", Map.of("id", snapshot)));
        row(
                "team_element",
                "workspace_id",
                workspace,
                "snapshot_id",
                snapshot,
                "element_id",
                "e1",
                "kind",
                "cell",
                "label",
                "A cell",
                "text",
                "A line",
                "first_line",
                1,
                "last_line",
                1);
        row(
                "team_context",
                "workspace_id",
                workspace,
                "version_id",
                version,
                "text",
                CANARY,
                "shared_with_review",
                false);
    }

    /** A pairing request that the person approved for their editor host (ADR 0175). */
    private void seedHostPairing(Subject person) {
        Timestamp now = Timestamp.from(Instant.now());
        row(
                "host_pairing",
                "code_hash",
                CANARY + "-pairing-" + person.account(),
                "code_choices",
                "BCDFGHJK,LMNPQRST,VWXZBCDF",
                "code_challenge",
                "challenge",
                "client_kind",
                "FIGMA_PLUGIN",
                "device_label",
                CANARY + " Figma",
                "status",
                "APPROVED",
                "approved_account_id",
                person.account(),
                "created_at",
                now,
                "expires_at",
                now);
    }

    /** A growth point of the person in their workspace; person erasure deletes it. */
    private void seedGrowthPoint(Subject person) {
        row(
                "growth_point",
                "portable_id",
                UUID.randomUUID(),
                "revision",
                1L,
                "workspace_id",
                person.workspace(),
                "account_id",
                person.account(),
                "made_by",
                "REVIEW",
                "identity_key",
                "software-engineering/say-how-to-verify",
                "comparability_class",
                "c1",
                "canonical_item_key",
                "0".repeat(64),
                "outcome",
                "MET",
                "occurred_week",
                LocalDate.of(2026, 11, 23),
                "state",
                "ACTIVE");
    }

    /**
     * The person's own mentor question with its request, attempt, event and answering Slack post, the person's ordering
     * row, and a question that the person asked a project team with its request and attempt. Each attempt has a basis
     * with one edge.
     * Row-level security hides these rows from an unbound application role, so the table owner writes and reads them.
     */
    private void seedMentor(Subject person) {
        long account = person.account();
        long workspace = person.workspace();
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Mentor', now())",
                team,
                workspace);
        UUID own = mentorSource(account, workspace, "SLACK", 7L, "PERSONAL", null, null);
        UUID ownRequest = mentorRequest(account, own, "PERSONAL", null, null, null);
        personalAnswer(account, mentorAttempt(ownRequest));
        mentorEffect(account, workspace, ownRequest, "PERSONAL", null);
        mentorPlace(account, workspace, ownRequest);
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, binding_id, native_event_id, kind, source_id, request_id,
                    disposition, source_ref, occurred_at, received_at)
                VALUES (?, ?, 7, ?, 'MESSAGE', ?, ?, 'OPENED', 'provider-event:1', now(), now())
                """, event, account, CANARY + "-event-" + account, own, ownRequest);
        seeded.add(new SeededRow("mentor_event", Map.of("id", event)));
        replyCoverage(account, workspace, ownRequest, CANARY + "-coverage-" + account);
        owner.update("INSERT INTO mentor_owner(account_id, created_at) VALUES (?, now())", account);
        seeded.add(new SeededRow("mentor_owner", Map.of("account_id", account)));
        UUID review = teamReview(person, team);
        UUID asked = mentorSource(account, workspace, "APP", null, "TEAM", team, review);
        UUID askedRequest = mentorRequest(account, asked, "TEAM", team, workspace, review);
        mentorAttempt(askedRequest);
        mentorEffect(account, workspace, askedRequest, "TEAM", team);
    }

    /** The request's terminal effect, with the person as its route's asker. */
    private void mentorEffect(long account, long workspace, UUID request, String ownerKind, @Nullable UUID team) {
        UUID effect = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, ?, 'ANSWER', 'APP', 'T1', 'APP', 'T1', 'T1', '1700000000.000100', 7, ?,
                    ?, ?, 1, 1, 1, 'PERSONAL', now() + interval '1 hour', 0, now())
                """,
                effect,
                account,
                ownerKind,
                team,
                workspace,
                request,
                "request:" + request + ":terminal",
                account,
                CANARY + "-asker-" + account,
                "f".repeat(64));
        seeded.add(new SeededRow("mentor_effect", Map.of("id", effect)));
    }

    /** The person's app place in the workspace, with the question that opened their request and its answer. */
    private void mentorPlace(long account, long workspace, UUID request) {
        UUID place = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_place(id, account_id, kind, workspace_id, created_at)
                VALUES (?, ?, 'APP', ?, now())
                """, place, account, workspace);
        seeded.add(new SeededRow("mentor_place", Map.of("id", place)));
        UUID message = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, text, created_at)
                VALUES (?, ?, ?, 'QUESTION', ?, ?, ?, now())
                """, message, account, place, "event-" + message, request, CANARY + "-question");
        seeded.add(new SeededRow("mentor_message", Map.of("id", message)));
        UUID answer = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, text, created_at)
                VALUES (?, ?, ?, 'ANSWER', ?, ?, ?, now())
                """, answer, account, place, answer.toString(), request, CANARY + "-answer");
        seeded.add(new SeededRow("mentor_message", Map.of("id", answer)));
    }

    /** Another person's own mentor question, with the Slack post that answers it. */
    void seedReplyCoverage(long account, long workspace, String sourceKey) {
        UUID source = mentorSource(account, workspace, "APP", null, "PERSONAL", null, null);
        replyCoverage(account, workspace, mentorRequest(account, source, "PERSONAL", null, null, null), sourceKey);
    }

    /** The delivery that answers a mentor question. Row-level security hides it from an unbound application role. */
    private void replyCoverage(long account, long workspace, UUID request, String sourceKey) {
        owner.update("""
                INSERT INTO reply_coverage(workspace_id, source_key, account_id, request_id, delivery_key)
                VALUES (?, ?, ?, ?, ?)
                """, workspace, sourceKey, account, request, sourceKey + "-delivery");
        seeded.add(new SeededRow("reply_coverage", Map.of("workspace_id", workspace, "source_key", sourceKey)));
    }

    private UUID mentorSource(
            long account,
            long workspace,
            String transport,
            @Nullable Long binding,
            String ownerKind,
            @Nullable UUID team,
            @Nullable UUID review) {
        UUID source = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id, review_id)
                VALUES (?, ?, ?, ?, ?, ?, 'MENTOR', '1700000000.000100', 'LIVE', ?, ?, ?, ?)
                """,
                source,
                account,
                binding,
                workspace,
                "D-" + source,
                CANARY + "-" + source,
                transport,
                ownerKind,
                team,
                review);
        seeded.add(new SeededRow("mentor_source", Map.of("id", source)));
        return source;
    }

    private UUID mentorRequest(
            long account,
            UUID source,
            String ownerKind,
            @Nullable UUID team,
            @Nullable Long workspace,
            @Nullable UUID review) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, owner_kind, team_id,
                    workspace_id, review_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'app-message:1', ?, ?, ?, ?)
                """, request, account, source, ownerKind, team, workspace, review);
        seeded.add(new SeededRow("mentor_request", Map.of("id", request)));
        return request;
    }

    private UUID mentorAttempt(UUID request) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                SELECT ?, account_id, id, 1, 'INTERACTIVE', 'QUEUED', 0, 0, now(), now() + interval '1 hour', now(),
                    owner_kind, team_id, workspace_id FROM mentor_request WHERE id = ?
                """, attempt, request);
        seeded.add(new SeededRow("mentor_attempt", Map.of("id", attempt)));
        // What the attempt read: a basis with one edge, owned as the attempt is.
        owner.update("""
                INSERT INTO mentor_attempt_basis(attempt_id, account_id, owner_kind, team_id, workspace_id, recorded_at)
                SELECT id, account_id, owner_kind, team_id, workspace_id, now() FROM mentor_attempt WHERE id = ?
                """, attempt);
        seeded.add(new SeededRow("mentor_attempt_basis", Map.of("attempt_id", attempt)));
        owner.update("""
                INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, team_id, workspace_id,
                    kind, ref_id, ref_revision, bounded)
                SELECT attempt_id, 0, account_id, owner_kind, team_id, workspace_id, 'MESSAGE', ?, '1', false
                FROM mentor_attempt_basis WHERE attempt_id = ?
                """, CANARY, attempt);
        seeded.add(new SeededRow("mentor_attempt_basis_edge", Map.of("attempt_id", attempt, "ordinal", 0)));
        return attempt;
    }

    private void personalAnswer(long account, UUID attempt) {
        UUID run = UUID.randomUUID();
        owner.update("""
                INSERT INTO agent_run(id, account_id, holder, kind, band, concurrency_key, deadline, authorization_stamp,
                    state, started_at, lease_epoch, leased_until)
                VALUES (?, ?, 'SERVER', 'ANSWER', 'INTERACTIVE', ?, now() + interval '1 hour', '{"account":0}',
                    'LEASED', now(), 1, now() + interval '1 minute')
                """, run, account, "place:" + UUID.randomUUID());
        seeded.add(new SeededRow("agent_run", Map.of("id", run)));
        owner.update("UPDATE mentor_attempt SET run_id = ? WHERE id = ?", run, attempt);
        UUID call = UUID.randomUUID();
        owner.update("""
                INSERT INTO llm_usage_event(id, job_type, source_type, source_id, source_attempt, run_id, lease_epoch,
                    model_kind, funding_source, payer_account_id, call_state, cost_bound_usd, settle_after, occurred_at, started_at)
                VALUES (?, 'PERSONAL_CONVERSATION', 'PERSONAL_CONVERSATION', ?, 1, ?, 1, 'CHAT', 'INSTANCE', ?,
                    'OPEN', 1, now() + interval '1 minute', now(), now())
                """, call, attempt, run, account);
        seeded.add(new SeededRow("llm_usage_event", Map.of("id", call)));
    }

    /** The person's contact settings. Row-level security hides the row from an unbound application role. */
    private void seedMentorContactSettings(Subject person) {
        owner.update("""
                INSERT INTO mentor_contact_settings(account_id, initiative, preferred_route, paused, revision, created_at,
                    updated_at)
                VALUES (?, 'OFTEN', 'SLACK_DM', true, 1, now(), now())
                """, person.account());
        seeded.add(new SeededRow("mentor_contact_settings", Map.of("account_id", person.account())));
    }

    /** The person's agreed check-in. Row-level security hides the row from an unbound application role. */
    private void seedMentorCheckIn(Subject person) {
        UUID checkIn = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_check_in(id, account_id, request_id, weekday, local_time, time_zone, state, revision,
                    created_at, updated_at)
                VALUES (?, ?, gen_random_uuid(), 'MONDAY', '09:00', 'Europe/Berlin', 'ACTIVE', 1, now(), now())
                """, checkIn, person.account());
        seeded.add(new SeededRow("mentor_check_in", Map.of("id", checkIn)));
    }

    /**
     * A Mentoring Plan that names the person in each role, and a milestone that the person changed. Row-level security
     * hides the rows from an unbound role.
     */
    private void seedMentoringPlanPerson(Subject person) {
        UUID plan = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentoring_plan(id, workspace_id, draft, revision, audience, created_at, updated_at)
                VALUES (?, ?, '{}', 1, 'NAMED_PEOPLE', now(), now())
                """, plan, person.workspace());
        for (String role : List.of("AUDIENCE", "CONTACT", "PUBLISHER")) {
            owner.update("""
                    INSERT INTO mentoring_plan_person(plan_id, role, account_id, workspace_id, created_at)
                    VALUES (?, ?, ?, ?, now())
                    """, plan, role, person.account(), person.workspace());
            seeded.add(new SeededRow("mentoring_plan_person", Map.of("plan_id", plan, "role", role)));
        }
        owner.update("""
                INSERT INTO mentoring_plan_person_milestone(account_id, plan_id, milestone, workspace_id, days_later,
                    left_out, done_at)
                VALUES (?, ?, 'merged', ?, 3, false, now())
                """, person.account(), plan, person.workspace());
        seeded.add(new SeededRow("mentoring_plan_person_milestone", Map.of("plan_id", plan)));
    }

    /** Erasure removes personal references while preserving security notices addressed to other accounts. */
    void seedRoleChangeNotifications(long account, long otherAccount) {
        for (String field : List.of("accountId", "actorAccountId")) {
            String event = "{\"accountId\":" + otherAccount + ",\"change\":{\"" + field + "\":" + account + "}}";
            row(
                    "event_publication",
                    "event_type",
                    "test.RoleChangeEmailRequested",
                    "listener_id",
                    "role-change-email-listener",
                    "serialized_event",
                    event);
            String key = "email:role-erasure:" + UUID.randomUUID();
            row(
                    "agent_action",
                    "kind",
                    "EMAIL",
                    "lane_key",
                    key,
                    "idempotency_key",
                    key,
                    "state",
                    "ADMITTED",
                    "wanted",
                    "PRESENT",
                    "seen",
                    "NOTHING",
                    "subject_account_id",
                    otherAccount,
                    "payload",
                    "{\"kind\":\"ROLE_CHANGED\",\"event\":" + event + "}");
        }
    }

    /** A share that another person addressed to the person: erasure deletes it with the person's received shares. */
    void seedReceivedSupportShare(long account, long sharer, long workspace) {
        row(
                "support_share",
                "account_id",
                sharer,
                "recipient_account_id",
                account,
                "workspace_id",
                workspace,
                "turn_id",
                UUID.randomUUID(),
                "created_at",
                Timestamp.from(Instant.now()),
                "expires_at",
                Timestamp.from(Instant.now().plusSeconds(86400)));
    }

    void seedScm(long user, long provider, long base) {
        row(
                "organization",
                "id",
                base,
                "native_id",
                base,
                "provider_id",
                provider,
                "login",
                "shared-organization-" + base);
        row(
                "team",
                "id",
                base + 1,
                "native_id",
                base + 1,
                "provider_id",
                provider,
                "organization_id",
                base,
                "slug",
                "shared-team-" + base);
        row(
                "repository",
                "id",
                base + 2,
                "native_id",
                base + 2,
                "provider_id",
                provider,
                "organization_id",
                base,
                "name_with_owner",
                "shared/repository-" + base);
        row("organization_membership", "organization_id", base, "user_id", user, "role", "MEMBER");
        row("team_membership", "team_id", base + 1, "user_id", user, "role", "MEMBER");
        row("team_repository_permission", "team_id", base + 1, "repository_id", base + 2, "permission", "READ");
        row("repository_collaborator", "repository_id", base + 2, "user_id", user, "permission", "READ");
        row(
                "milestone",
                "id",
                base + 3,
                "native_id",
                base + 3,
                "provider_id",
                provider,
                "repository_id",
                base + 2,
                "creator_id",
                user,
                "number",
                1,
                "state",
                "OPEN",
                "title",
                CANARY,
                "description",
                CANARY);
        row(
                "issue",
                "id",
                base + 4,
                "native_id",
                base + 4,
                "provider_id",
                provider,
                "repository_id",
                base + 2,
                "issue_type",
                "PULL_REQUEST",
                "author_id",
                user,
                "merged_by_id",
                user,
                "number",
                1,
                "state",
                "OPEN",
                "title",
                CANARY,
                "body",
                CANARY);
        row("issue_assignee", "issue_id", base + 4, "user_id", user);
        row("pull_request_requested_reviewers", "pull_request_id", base + 4, "user_id", user);
        row(
                "issue_comment",
                "id",
                base + 5,
                "native_id",
                base + 5,
                "provider_id",
                provider,
                "issue_id",
                base + 4,
                "author_id",
                user,
                "body",
                CANARY);
        row(
                "pull_request_review",
                "id",
                base + 6,
                "native_id",
                base + 6,
                "provider_id",
                provider,
                "pull_request_id",
                base + 4,
                "author_id",
                user,
                "state",
                "APPROVED",
                "body",
                CANARY);
        row(
                "pull_request_review_thread",
                "id",
                base + 7,
                "native_id",
                base + 7,
                "provider_id",
                provider,
                "pull_request_id",
                base + 4,
                "resolved_by_id",
                user,
                "state",
                "RESOLVED");
        row(
                "pull_request_review_comment",
                "id",
                base + 8,
                "native_id",
                base + 8,
                "provider_id",
                provider,
                "pull_request_id",
                base + 4,
                "review_id",
                base + 6,
                "thread_id",
                base + 7,
                "author_id",
                user,
                "body",
                CANARY);
        row(
                "git_commit",
                "id",
                base + 9,
                "repository_id",
                base + 2,
                "author_id",
                user,
                "committer_id",
                user,
                "sha",
                Long.toHexString(base).repeat(8).substring(0, 40),
                "author_email",
                CANARY,
                "committer_email",
                CANARY,
                "message",
                CANARY,
                "message_body",
                CANARY);
        row(
                "commit_contributor",
                "commit_id",
                base + 9,
                "user_id",
                user,
                "role",
                "CO_AUTHOR",
                "name",
                CANARY,
                "email",
                CANARY,
                "ordinal",
                0);
        // A commit of another author that the person only co-authored: its message is the author's text.
        row(
                "git_commit",
                "id",
                base + 20,
                "repository_id",
                base + 2,
                "sha",
                Long.toHexString(base + 20).repeat(8).substring(0, 40),
                "message",
                OTHER_AUTHORS_MESSAGE,
                "message_body",
                OTHER_AUTHORS_MESSAGE);
        row("commit_contributor", "commit_id", base + 20, "user_id", user, "role", "CO_AUTHOR", "ordinal", 1);
        row(
                "commit_identity_change",
                "target",
                "git_commit.author_id",
                "row_id",
                base + 9,
                "old_user_id",
                user,
                "new_user_id",
                user,
                "outcome",
                "resolved",
                "changed_at",
                Timestamp.from(Instant.now()));
        row("commit_file_change", "commit_id", base + 9, "filename", CANARY, "change_type", "MODIFIED");
    }

    /** A monitored repository of the workspace whose last listing names the person as a reader. */
    void seedResourceReader(long workspace, long provider, long readerNativeId, long base) {
        row(
                "repository_to_monitor",
                "id",
                base,
                "workspace_id",
                workspace,
                "name_with_owner",
                "readers/repository-" + base,
                "native_id",
                base,
                "generated_paths",
                "[]");
        row(
                "resource_reader",
                "workspace_id",
                workspace,
                "repository_to_monitor_id",
                base,
                "provider_id",
                provider,
                "reader_native_id",
                readerNativeId);
    }

    /** A dead GitHub delivery whose sender is the person with {@code githubUserId}. */
    void seedProviderEvent(long workspace, long githubUserId, String login) {
        row(
                "provider_event",
                "workspace_id",
                workspace,
                "provider",
                "github",
                "subject",
                "github.acme.app.issues",
                "source_server_url",
                "https://github.com",
                "scope_key",
                workspace + ":github.acme.app-" + githubUserId,
                "payload",
                ("{\"sender\":{\"login\":\"" + login + "\",\"id\":" + githubUserId + "}}")
                        .getBytes(StandardCharsets.UTF_8),
                "state",
                "LEASED",
                "lease_epoch",
                1,
                "leased_until",
                Timestamp.from(Instant.now().plusSeconds(300)));
    }

    void seedOutline(long workspace, long connection, String subject) {
        seedOutline(workspace, connection, subject, 999000L);
    }

    void seedOutline(long workspace, long connection, String subject, long collectionId) {
        row(
                "outline_collection",
                "id",
                collectionId,
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "collection_id",
                UUID.randomUUID().toString(),
                "state",
                "ENABLED",
                "sync_status",
                "COMPLETE");
        row(
                "outline_document",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "document_id",
                UUID.randomUUID().toString(),
                "collection_id",
                UUID.randomUUID().toString(),
                "created_by_subject",
                subject,
                "created_by_name",
                CANARY,
                "updated_by_subject",
                subject,
                "updated_by_name",
                CANARY,
                "collaborator_subjects",
                "[\"" + subject + "\"]",
                "title",
                TEAM_DOCUMENT,
                "slug",
                TEAM_DOCUMENT,
                "body_markdown",
                TEAM_DOCUMENT,
                "content_hash",
                TEAM_DOCUMENT);
    }

    private void singletonAttribution(String table, String column, long account) {
        if (jdbc.update("UPDATE " + table + " SET " + column + "=? WHERE id=1", account) == 0) {
            row(table, "id", 1L, column, account);
            insertedSingletons.add(table);
        } else {
            seeded.add(new SeededRow(table, Map.of("id", 1L)));
        }
    }

    /**
     * Deletes the instance-wide rows that {@link #seed} created. No database cleanup runs between test classes, and a
     * configured product feedback destination, for one, changes where a later class's reports go.
     */
    void removeInsertedSingletons() {
        insertedSingletons.forEach(table -> owner.update("DELETE FROM " + table + " WHERE id=1"));
        insertedSingletons.clear();
    }

    private UUID copyIdOf(UUID feedbackId, long workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM feedback_copy WHERE feedback_id=? AND workspace_id=? ORDER BY position LIMIT 1",
                UUID.class,
                feedbackId,
                workspace));
    }

    private void row(String table, Object... fields) {
        Map<String, Object> values = new HashMap<>();
        for (int index = 0; index < fields.length; index += 2) {
            if (!(fields[index] instanceof String name))
                throw new IllegalArgumentException("A column name is required");
            values.put(name, fields[index + 1]);
        }
        var columns = jdbc.queryForList(
                "SELECT column_name,data_type FROM information_schema.columns WHERE table_schema='public' AND table_name=?",
                table);
        if (columns.stream().anyMatch(column -> "id".equals(column.get("column_name"))) && !values.containsKey("id")) {
            String type = columns.stream()
                    .filter(column -> "id".equals(column.get("column_name")))
                    .map(column -> String.valueOf(column.get("data_type")))
                    .findFirst()
                    .orElseThrow();
            values.put("id", type.equals("uuid") ? UUID.randomUUID() : generatedIdBase + seeded.size());
        }
        List<String> keyNames = strings(
                "SELECT a.attname FROM pg_index i JOIN pg_attribute a ON a.attrelid=i.indrelid AND a.attnum=ANY(i.indkey) WHERE i.indrelid=CAST(? AS regclass) AND i.indisprimary ORDER BY a.attnum",
                table);
        for (String key : keyNames) {
            if (!values.containsKey(key)) {
                String type = columns.stream()
                        .filter(column -> key.equals(column.get("column_name")))
                        .map(column -> String.valueOf(column.get("data_type")))
                        .findFirst()
                        .orElseThrow();
                values.put(key, type.startsWith("timestamp") ? Timestamp.from(Instant.now()) : UUID.randomUUID());
            }
        }
        if ("account_export".equals(table)) {
            new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())))
                    .executeWithoutResult(status -> {
                        owner.queryForList(ReadyExportFence.LOCK, values.get("account_id"));
                        new SchemaRowSeeder(owner).insert(table, values);
                    });
        } else if (OWNER_READ.contains(table) && !"reply_coverage".equals(table)) {
            new SchemaRowSeeder(owner).insert(table, values);
        } else {
            rows.insert(table, values);
        }
        Map<String, Object> keys = new HashMap<>();
        for (String key : keyNames) keys.put(key, Objects.requireNonNull(values.get(key)));
        seeded.add(new SeededRow(table, Map.copyOf(keys)));
    }

    /**
     * A result of migrated history, of no developer, in the person's workspace, with a mark. It has no copy record,
     * so the erasure clears its text and its mark's text and keeps the rows.
     */
    private void seedMigratedResult(Subject person) {
        UUID migrated = UUID.randomUUID();
        UUID mark = UUID.randomUUID();
        new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())))
                .executeWithoutResult(status -> {
                    // Only the 1.0 upgrade wrote migrated results, past the guard that refuses a new one.
                    jdbc.execute("SET LOCAL session_replication_role=replica");
                    jdbc.update("""
                            INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)
                              || jsonb_build_object('id', ?::text, 'person_account_id', NULL, 'outcome', 'MET',
                                'severity', NULL, 'summary', ?::text, 'explanation', ?::text,
                                'evidence', jsonb_build_object('quote', ?::text), 'example', NULL,
                                'evidence_version', 0, 'ended_at', r.recorded_at, 'end_reason', 'REPLACED'))).*
                            FROM result r WHERE r.id=? AND r.workspace_id=?
                            """, migrated.toString(), CANARY, CANARY, CANARY, person.result(), person.workspace());
                    jdbc.update(
                            "INSERT INTO result_mark(id,workspace_id,result_id,kind,reason,created_at)"
                                    + " VALUES (?,?,?,'INCORRECT',?,now())",
                            mark,
                            person.workspace(),
                            migrated,
                            CANARY);
                });
        seeded.add(new SeededRow("result", Map.of("id", migrated)));
        seeded.add(new SeededRow("result_mark", Map.of("id", mark)));
    }

    private List<String> strings(String sql, Object... arguments) {
        return jdbc.query(sql, (result, index) -> Objects.requireNonNull(result.getString(1)), arguments);
    }

    List<List<String>> snapshot() {
        return seeded.stream().map(this::read).toList();
    }

    private List<String> read(SeededRow row) {
        List<Object> arguments = new ArrayList<>();
        List<String> predicates = new ArrayList<>();
        row.keys().forEach((key, value) -> {
            predicates.add("t.\"" + key + "\"=?");
            arguments.add(value);
        });
        // The unbound application role cannot see protected rows.
        boolean hidden = row.table().startsWith("mentor_") || OWNER_READ.contains(row.table());
        JdbcTemplate reader = hidden ? owner : jdbc;
        return reader.query(
                "SELECT to_jsonb(t)::text FROM \"" + row.table() + "\" t WHERE " + String.join(" AND ", predicates),
                (result, index) -> Objects.requireNonNull(result.getString(1)),
                arguments.toArray());
    }

    void assertNoPersonalContentOrReferences(Subject person, ObjectMapper mapper) {
        for (var row : seeded) {
            var remaining = read(row);
            if (row.table().equals("thread_message"))
                assertThat(remaining).as("erased thread message").isEmpty();
            if (row.table().equals("comment_placement"))
                assertThat(remaining).as("erased comment").isEmpty();
            if (row.table().equals("agent_run")) assertThat(remaining).isEmpty();
            if (row.table().equals("llm_usage_event")) assertThat(remaining).hasSize(1);
            // A copied identity holds only a provider identity, so no canary or reference finds a kept one.
            if (row.table().endsWith("_copied_identity"))
                assertThat(remaining).as("erased copied identity").isEmpty();
            for (String json : remaining) {
                assertThat(json)
                        .as("personal content in seeded %s", row.table())
                        .doesNotContain(CANARY);
                var data = mapper.readTree(json);
                if (row.table().equals("llm_usage_event")
                        && data.path("source_type").asString().equals("PERSONAL_CONVERSATION")) {
                    assertThat(data.path("call_state").asString()).isEqualTo("SETTLED");
                    assertThat(data.path("cost_bound_usd").asDouble()).isEqualTo(1);
                    for (String link : List.of("run_id", "source_id", "payer_account_id")) {
                        assertThat(data.path(link).isNull()).as(link).isTrue();
                    }
                }
                if (row.table().equals("outline_document")) {
                    // The document is the team's work: the erasure takes the person off it and keeps its words.
                    for (String field : List.of("title", "slug", "body_markdown", "content_hash"))
                        assertThat(data.path(field).asString())
                                .as("kept Outline field %s", field)
                                .isEqualTo(TEAM_DOCUMENT);
                    for (String field :
                            List.of("created_by_subject", "created_by_name", "updated_by_subject", "updated_by_name")) {
                        assertThat(data.path(field).isNull())
                                .as("erased Outline field %s", field)
                                .isTrue();
                    }
                    assertThat(data.path("collaborator_subjects")).isEmpty();
                }
                if (row.table().equals("person_data_request")) {
                    assertThat(data.path("scope_json").isNull()).isTrue();
                    assertThat(data.path("selections_json").isNull()).isTrue();
                    var receipts = mapper.readTree(data.path("completed_json").asString());
                    receipts.properties()
                            .forEach(step -> assertThat(step.getValue()
                                            .path("administratorAccountId")
                                            .asLong(-1))
                                    .isNotEqualTo(person.account()));
                }
                var references = strings(
                        "SELECT a.attname FROM pg_constraint c JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=ANY(c.conkey) WHERE c.contype='f' AND c.conrelid=CAST(? AS regclass) AND c.confrelid IN ('account'::regclass,'\"user\"'::regclass)",
                        row.table());
                for (String reference : references) {
                    if (row.table().equals("agent_action")
                            && reference.equals("subject_account_id")
                            && data.path("payload").path("kind").asString().equals("ROLE_CHANGED")) {
                        assertThat(data.path(reference).asLong(-1))
                                .as("the retained notice belongs to another recipient")
                                .isNotEqualTo(person.account());
                        for (String field : List.of("accountId", "actorAccountId")) {
                            assertThat(data.path("payload")
                                            .path("event")
                                            .path("change")
                                            .path(field)
                                            .asLong(-1))
                                    .as("the retained notice has no erased %s", field)
                                    .isNotEqualTo(person.account());
                        }
                        continue;
                    }
                    assertThat(data.path(reference).isNull())
                            .as("personal reference %s.%s", row.table(), reference)
                            .isTrue();
                }
            }
        }
    }
}
