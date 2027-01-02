package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.signin.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Additional rows of one person, linked to the integration scenario's real account, workspace and review. */
final class PersonErasureAllStoresFixture {
    static final String CANARY = "person-all-stores-canary";
    private static final String TEAM_DOCUMENT = "team-document-words";
    static final String OTHER_AUTHORS_MESSAGE = "A message that another author wrote";
    private static final Set<String> OWNER_WRITE = Set.of(
            "connection_member",
            "agreed_moment",
            "artifact",
            "artifact_dependency",
            "review_target",
            "run_event",
            "comment_placement",
            "account_export",
            "notification_subscription",
            "github.repository_access",
            "github.discussion",
            "github.discussion_comment",
            "github.project",
            "github.project_status_update",
            "github.project_field_value",
            "slack.direct_message_grant",
            "figma.file",
            "figma.member_grant",
            "figma.file_access",
            "outline.collection",
            "outline.group",
            "outline.document",
            "outline.document_user",
            "outline.group_membership",
            "outline.collection_membership",
            "outline.document_collaborator",
            "outline.comment",
            "outline.revision",
            "gitlab.project_access",
            "evaluation_case",
            "workflow_conversation",
            "captured_work",
            "captured_version",
            "slack.channel_member",
            "personal_message_delivery",
            "personal_message_place",
            "slack.team_member",
            "board_feedback",
            "workflow_decision",
            "learning_entry_version",
            "emergency_access",
            "item_news_head",
            "feedback_plan_problem",
            "feedback_plan",
            "send_intent",
            "item_news",
            "person_quiet",
            "send_pass",
            "session_item_read",
            "feedback_plan_ended_session",
            "session_person");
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

    /** A seeded row with every column, as a backup holds it. */
    record HeldRow(String table, Map<String, Object> keys, Map<String, @Nullable Object> columns) {}

    PersonErasureAllStoresFixture(JdbcTemplate jdbc) {
        this(jdbc, 996100L);
    }

    PersonErasureAllStoresFixture(JdbcTemplate jdbc, long generatedIdBase) {
        this.jdbc = jdbc;
        this.generatedIdBase = generatedIdBase;
        rows = new SchemaRowSeeder(jdbc);
    }

    void seed(Subject person, ItemIndexService items) {
        long account = person.account();
        long workspace = person.workspace();
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp later = Timestamp.from(Instant.now().plusSeconds(86400));
        row("auth_rate_limit_bucket", "id", AuthRateLimitFilter.accountKey(RateLimit.EXPORT, Long.toString(account)));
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
        row("notification_subscription", "account_id", account, "kind", "WORKSPACE_ALERTS", "enabled", true);
        singletonAttribution("instance_llm_settings", "updated_by_account_id", account);
        row(
                "slack.channel",
                "workspace_id",
                workspace,
                "slack_team_id",
                "T1",
                "slack_channel_id",
                "C3",
                "channel_name",
                "shared-channel");
        row("slack.participant_consent", "workspace_id", workspace, "slack_team_id", "T1", "slack_user_id", "UTARGET");
        row(
                "slack.channel_consent_event",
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
        // The erasure of the admin goes on during the pause, and the pause stays.
        owner.update("UPDATE connection SET paused_at=?,paused_by=? WHERE id=?", now, account, connection);
        seeded.add(new SeededRow("connection", Map.of("id", connection)));
        row(
                "slack.channel",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "server_id",
                Objects.requireNonNull(
                        jdbc.queryForObject("SELECT server_id FROM connection WHERE id=?", Long.class, connection)),
                "slack_team_id",
                "T1",
                "slack_channel_id",
                "C2");
        row(
                "slack.channel_member",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "slack_team_id",
                "T1",
                "slack_channel_id",
                "C2",
                "slack_user_id",
                "UTARGET");
        UUID place = UUID.randomUUID();
        long organization = organizationOf(workspace);
        row("first_admin", "organization_id", organization, "server_id", person.provider(), "subject", "42");
        row(
                "emergency_access",
                "workspace_id",
                workspace,
                "instance_admin_id",
                account,
                "reason",
                CANARY,
                "started_at",
                now,
                "expires_at",
                Timestamp.from(now.toInstant().plusSeconds(3600)));
        row(
                "personal_message_place",
                "organization_id",
                organization,
                "id",
                place,
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "account_id",
                account,
                "channel",
                "DPRIVATE",
                "sender",
                "UTARGET",
                "native_id",
                "123.4",
                "revision",
                "123.5");
        row(
                "personal_message_delivery",
                "organization_id",
                organization,
                "place_id",
                place,
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "account_id",
                account,
                "channel",
                "DPRIVATE",
                "message_id",
                UUID.randomUUID(),
                "delivery_key",
                CANARY,
                "state",
                "confirmed",
                "updated_at",
                now);
        row(
                "slack.team_member",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "slack_team_id",
                "T1",
                "slack_user_id",
                "UTARGET",
                "guest",
                false);
        row(
                "slack.direct_message_grant",
                "workspace_id",
                workspace,
                "account_id",
                account,
                "connection_id",
                connection,
                "slack_user_id",
                "UTARGET",
                "granted_at",
                now);
        row("connection_member", "workspace_id", workspace, "connection_id", connection, "account_id", account);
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
                account,
                "closed_at",
                Timestamp.from(Instant.now()),
                "close_reason",
                "NOT_NEEDED",
                "closed_by",
                account);
        row("activity_automation", "workspace_id", workspace, "user_id", person.user());
        row(
                "review_batch",
                "workspace_id",
                workspace,
                "kind",
                "slack.thread",
                "from_at",
                now,
                "to_at",
                later,
                "requested_by_account_id",
                account,
                "confirmed_by_account_id",
                account);
        var moment = UUID.randomUUID();
        row(
                "agreed_moment",
                "id",
                UUID.randomUUID(),
                "workspace_id",
                workspace,
                "account_id",
                account,
                "destination",
                "follow-up",
                "cause_id",
                "later",
                "due_at",
                later,
                "delivered",
                false);
        owner.update(
                "INSERT INTO agreed_moment(id,workspace_id,destination,cause_id,due_at,delivered) VALUES(?,?,'review','schedule',?,false)",
                moment,
                workspace,
                later);
        row(
                "review_schedule",
                "workspace_id",
                workspace,
                "kind",
                "slack.thread",
                "lookback_days",
                1,
                "moment_id",
                moment,
                "created_by_account_id",
                account);
        jdbc.update(
                "UPDATE review SET requested_by_id=? WHERE id=? AND workspace_id=?",
                account,
                person.review(),
                workspace);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id FROM review_check WHERE id=? AND workspace_id=?",
                Long.class,
                person.result(),
                workspace));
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
                "settled",
                "found_by",
                "REQUEST",
                "item_version",
                "v1",
                "actor_user_id",
                person.user(),
                "on_behalf_of_user_id",
                person.user(),
                "requested_by_id",
                account,
                "evidence",
                "{\"participants\":[{\"userId\":" + person.user() + "}],\"text\":\"" + CANARY + "\"}");
        row(
                "item_event_change",
                "workspace_id",
                workspace,
                "event_id",
                event,
                "n",
                1,
                "field",
                "assignee",
                "side",
                "NEW",
                "user_id",
                person.user());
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
                "check_mark",
                "workspace_id",
                workspace,
                "check_id",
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
        UUID finding = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM finding WHERE check_id=? AND workspace_id=?", UUID.class, person.result(), workspace));
        row("feedback_response", "workspace_id", workspace, "feedback_id", finding, "comment", CANARY);
        UUID problemId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT problem_id FROM finding WHERE check_id=? AND workspace_id=?",
                UUID.class,
                person.result(),
                workspace));
        seeded.add(new SeededRow("problem", Map.of("id", problemId)));
        // The capture of the person's review copied the person's own words: a copied identity of its review item.
        Long copiedIdentity = jdbc.queryForObject("""
                INSERT INTO review_item_copied_identity (workspace_id, review_id, practice_id, item_id, provider_type,
                    server_id, subject, team_id)
                SELECT m.workspace_id, m.review_id, m.practice_id, m.item_id, p.type, p.id, i.provider_user_key,
                    NULL
                FROM review_item m, identity i JOIN integration_server p ON p.id=i.server_id
                WHERE m.review_id=(SELECT review_id FROM review_check WHERE id=? AND workspace_id=?) AND m.workspace_id=?
                  AND i.account_id=? AND p.type IN ('GITHUB','GITLAB')
                ORDER BY m.practice_id, m.item_id, i.id LIMIT 1
                RETURNING id
                """, Long.class, person.result(), workspace, workspace, account);
        seeded.add(new SeededRow("review_item_copied_identity", Map.of("id", Objects.requireNonNull(copiedIdentity))));
        // An earlier result of the person saw the same problem: a copy of the subject's result, with a review of its
        // own.
        UUID priorReview = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v)
                  || jsonb_build_object('id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL))).*
                FROM review v WHERE v.id=(SELECT review_id FROM review_check WHERE id=? AND workspace_id=?)
                """, priorReview.toString(), person.result(), workspace);
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id=(SELECT review_id FROM review_check WHERE id=? AND workspace_id=?)
                """, priorReview.toString(), person.result(), workspace);
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'state', 'LISTED', 'job_id', NULL))).*
                FROM review_item m WHERE m.review_id=(SELECT review_id FROM review_check WHERE id=? AND workspace_id=?)
                """, priorReview.toString(), person.result(), workspace);
        // One statement: a Not met result must have its finding and its quotes when the statement ends.
        UUID priorResult = UUID.randomUUID();
        jdbc.update(
                """
                WITH copied AS (
                  INSERT INTO review_check SELECT (jsonb_populate_record(NULL::review_check, to_jsonb(r)
                    || jsonb_build_object('id', ?::text, 'review_id', ?::text, 'target_id', NULL,
                      'recorded_at', r.recorded_at - interval '1 hour'))).*
                  FROM review_check r WHERE r.id=? AND r.workspace_id=? RETURNING id),
                seen AS (
                  INSERT INTO finding SELECT (jsonb_populate_record(NULL::finding, to_jsonb(s)
                    || jsonb_build_object('id', gen_random_uuid(), 'check_id', (SELECT id FROM copied)::text))).*
                  FROM finding s WHERE s.check_id=? AND s.workspace_id=? RETURNING check_id)
                INSERT INTO evidence SELECT (jsonb_populate_record(NULL::evidence, to_jsonb(e)
                  || jsonb_build_object('id', gen_random_uuid()::text, 'check_id', (SELECT id FROM copied)::text,
                                        'writer_account_ids', ARRAY[?::bigint]))).*
                FROM evidence e WHERE e.check_id=? AND e.workspace_id=?
                """,
                priorResult.toString(),
                priorReview.toString(),
                person.result(),
                workspace,
                person.result(),
                workspace,
                account,
                person.result(),
                workspace);
        seeded.add(new SeededRow("review", Map.of("id", priorReview)));
        for (UUID result : List.of(person.result(), priorResult)) {
            if (result.equals(priorResult)) seeded.add(new SeededRow("review_check", Map.of("id", result)));
            seeded.add(new SeededRow("finding", Map.of("check_id", result, "problem_id", problemId)));
            for (UUID quote : jdbc.queryForList(
                    "SELECT id FROM evidence WHERE check_id=? AND workspace_id=?", UUID.class, result, workspace))
                seeded.add(new SeededRow("evidence", Map.of("id", quote)));
        }
        seedWorkflowDecision(person);
        seedLearningVersion(person);
        row(
                "text_source",
                "workspace_id",
                workspace,
                "feedback_id",
                person.feedback(),
                "check_id",
                person.result(),
                "problem_id",
                problemId,
                "person_account_id",
                account,
                "ordinal",
                1);
        long practice = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM review_check WHERE id=? AND workspace_id=?",
                Long.class,
                person.result(),
                workspace));
        seedBoardReview(person, practice, now, later, items);
        seedHostPairing(person);
        personalCall(person.account());
        seedProgramPerson(person);
        seedFeedbackPlan(person);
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

    /** After the import. The database refuses to store a pipeline for an author already marked as erased. */
    void restrictAuthor(Subject person) {
        row(
                "identity_restriction",
                "server_id",
                person.provider(),
                "provider_user_key",
                "42",
                "provider_team_id",
                "",
                "kind",
                "ERASED");
    }

    private long organizationOf(long workspace) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT organization_id FROM workspace WHERE id=?", Long.class, workspace));
    }

    void seedRuntime(Subject person, long otherAccount) {
        long workspace = person.workspace();
        var run = UUID.randomUUID();
        var target = UUID.randomUUID();
        String shared = "{\"text\":\"" + CANARY + "\"}";
        owner.update("""
                INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                    queued_at,ended_at,last_position) VALUES (?,?,?,'{"id":"1","workflow":"default","digest":"fixture"}','[]',now(),now(),1)
                """, workspace, person.review(), run);
        owner.update("""
                INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,
                    item_id,person_account_id,role,closed_at,closure_digest,closure,check_id)
                SELECT ?,workspace_id,review_id,?,practice_version_id,practice_id,item_id,?,'AUTHOR',now(),?,
                    CAST(? AS jsonb),id FROM review_check WHERE workspace_id=? AND id=?
                """, target, run, person.account(), CANARY, shared, workspace, person.result());
        seeded.add(new SeededRow("review_target", Map.of("id", target)));
        owner.update("""
                INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,
                    item_id,person_account_id,role,closed_at,closure_digest,closure,reason)
                SELECT gen_random_uuid(),workspace_id,review_id,run_id,practice_version_id,practice_id,
                    item_id,?,role,closed_at,closure_digest,closure,'WITHHELD'
                FROM review_target WHERE workspace_id=? AND id=?
                """, otherAccount, workspace, target);
        row("run_event", "workspace_id", workspace, "run_id", run, "position", 1L, "event", shared);
        // Keep this copy independent of the run. Its withdrawal must not erase the events on the target store's behalf.
        var artifact = UUID.randomUUID();
        row(
                "artifact",
                "organization_id",
                organizationOf(workspace),
                "workspace_id",
                workspace,
                "id",
                artifact,
                "state",
                "ready",
                "expires_at",
                Timestamp.from(Instant.now().plusSeconds(86400)),
                "object_version",
                CANARY,
                "object_key",
                new byte[65],
                "metadata",
                shared);
        row(
                "artifact_dependency",
                "workspace_id",
                workspace,
                "artifact_id",
                artifact,
                "ordinal",
                -1,
                "account_id",
                person.account());
        row(
                "artifact_dependency",
                "workspace_id",
                workspace,
                "artifact_id",
                artifact,
                "ordinal",
                1,
                "source_key",
                CANARY);
    }

    /**
     * A board that the person sent for a review, that review with its result, and the feedback written for the board. The
     * review is a copy of the person's review that names the captured version. The result names no person, so only the
     * review's requester finds it. The feedback rests on the version, so it goes with it.
     */
    private void seedBoardReview(
            Subject person, long practice, Timestamp now, Timestamp later, ItemIndexService items) {
        long workspace = person.workspace();
        long work = Objects.requireNonNull(
                owner.queryForObject("SELECT nextval('public.captured_work_id_seq')", Long.class));
        row(
                "captured_work",
                "id",
                work,
                "workspace_id",
                workspace,
                "kind",
                "figma.board",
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
        items.submit(workspace, new ItemKind(ItemKind.CAPTURED_BOARD), work);
        long item = items.findSubmission(workspace, ItemKind.CAPTURED_BOARD, work)
                .orElseThrow()
                .itemId();
        UUID capture = UUID.randomUUID();
        row(
                "evaluation_case",
                "id",
                capture,
                "workspace_id",
                workspace,
                "account_id",
                person.account(),
                "item_id",
                item,
                "item_version",
                version.toString(),
                "captured_at",
                now,
                "dependencies",
                new ObjectMapper()
                        .writeValueAsString(Map.of(
                                "kind",
                                "figma.board",
                                "discussion",
                                List.of(),
                                "sourceRepositories",
                                List.of(),
                                "limitations",
                                List.of(),
                                "identities",
                                List.of(),
                                "repositories",
                                List.of(),
                                "roles",
                                List.of(),
                                "writers",
                                List.of())),
                "note",
                CANARY,
                "note_edited_at",
                now);
        row(
                "workflow_conversation",
                "id",
                UUID.randomUUID(),
                "workspace_id",
                workspace,
                "account_id",
                person.account(),
                "workflow_key",
                "demo",
                "created_at",
                now,
                "stopped",
                false);
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'origin', 'REQUEST', 'event_id', NULL, 'batch_id', NULL, 'request_key', NULL,
                  'request_digest', NULL, 'requested_by_id', ?::bigint, 'item_id', ?::bigint, 'item_version', ?::text,
                  'audience', 'BOARD', 'version_kind', 'SUBMITTED_VERSION'))).*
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
                    'job_id', NULL,
                    'detail', '{}'::jsonb))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ? AND m.practice_id = ?
                """, review.toString(), item, version.toString(), person.review(), workspace, practice);
        jdbc.update(
                """
                INSERT INTO review_check SELECT (jsonb_populate_record(NULL::review_check, to_jsonb(r) || jsonb_build_object(
                  'id', ?::text, 'review_id', ?::text, 'target_id', NULL, 'item_id', ?::bigint, 'revision', ?::text,
                  'about_account_id', NULL, 'about_role', NULL, 'outcome', 'MET', 'summary', ?::text, 'explanation', NULL,
                  'example_note', NULL, 'warrants', NULL))).*
                FROM review_check r WHERE r.id = ? AND r.workspace_id = ?
                """,
                result.toString(),
                review.toString(),
                item,
                version.toString(),
                CANARY,
                person.result(),
                workspace);
        seeded.add(new SeededRow("review_check", Map.of("id", result)));
        UUID boardFeedback = UUID.randomUUID();
        owner.update("""
                INSERT INTO board_feedback(id, workspace_id, board_id, review_id, request_id, body, created_at)
                VALUES (?, ?, ?, ?, gen_random_uuid(), ?, now())
                """, boardFeedback, workspace, work, review, CANARY);
        owner.update("""
                INSERT INTO board_feedback_source(feedback_id, ordinal, workspace_id, version_id, cited)
                VALUES (?, 0, ?, ?, FALSE)
                """, boardFeedback, workspace, version);
        seeded.add(new SeededRow("board_feedback", Map.of("id", boardFeedback)));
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

    private void personalCall(long account) {
        UUID call = UUID.randomUUID();
        owner.update("""
                INSERT INTO llm_usage_event(organization_id, id, job_type, source_type, source_id, source_attempt, lease_epoch,
                    model_kind, funding_source, payer_account_id, call_state, cost_bound_usd, settle_after, occurred_at, started_at)
                SELECT organization_id, ?, 'PERSONAL_CONVERSATION', 'PERSONAL_CONVERSATION', ?, 1, 1, 'CHAT', 'INSTANCE', id,
                    'OPEN', 1, now() + interval '1 minute', now(), now()
                FROM account WHERE id=?
                """, call, UUID.randomUUID(), account);
        seeded.add(new SeededRow("llm_usage_event", Map.of("id", call)));
    }

    /**
     * A program that the person wrote and that names them in each role, and a step that the person changed. Row-level security
     * hides the rows from an unbound role.
     */
    private void seedProgramPerson(Subject person) {
        UUID program = UUID.randomUUID();
        owner.update("""
                INSERT INTO plan_program(id, workspace_id, draft, author_id, revision, audience, created_at, updated_at)
                VALUES (?, ?, '{}', ?, 1, 'NAMED_PEOPLE', now(), now())
                """, program, person.workspace(), person.account());
        for (String role : List.of("AUDIENCE", "CONTACT", "PUBLISHER")) {
            owner.update("""
                    INSERT INTO plan_program_person(program_id, role, account_id, workspace_id, created_at)
                    VALUES (?, ?, ?, ?, now())
                    """, program, role, person.account(), person.workspace());
            seeded.add(new SeededRow("plan_program_person", Map.of("program_id", program, "role", role)));
        }
        owner.update("""
                INSERT INTO plan_step(id, account_id, program_id, step_key, workspace_id, days_later,
                    left_out, done_at)
                VALUES (gen_random_uuid(), ?, ?, 'merged', ?, 3, false, now())
                """, person.account(), program, person.workspace());
        seeded.add(new SeededRow("plan_step", Map.of("program_id", program)));
    }

    /** The feedback plan of the item that the person's result is about, and what the person's Mentor left there. */
    private void seedFeedbackPlan(Subject person) {
        long workspace = person.workspace();
        seedFeedbackPlan(
                workspace,
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT item_id FROM review_check WHERE id=? AND workspace_id=?",
                        Long.class,
                        person.result(),
                        workspace)),
                person.account());
    }

    void seedFeedbackPlan(long workspace, long item, long account) {
        UUID problem = UUID.randomUUID();
        String mentor = "personal:" + workspace + "/" + account;
        String entry = problem + "|" + account + "|private";
        String name = Long.toString(account);
        owner.update(
                "INSERT INTO item_news_head(item_id,workspace_id,n,revision) VALUES (?,?,1,'A') ON CONFLICT DO NOTHING",
                item,
                workspace);
        owner.update("""
                INSERT INTO feedback_plan_problem(item_id,workspace_id,problem_id,state,version,revision,personal,serious,
                    places,names) VALUES (?,?,?,'OPEN',1,'A',true,false,ARRAY['7::' || ? || '.md'],ARRAY[?])
                """, item, workspace, problem, CANARY, CANARY);
        owner.update("""
                INSERT INTO feedback_plan(item_id,workspace_id,problem_id,person,account_id,place,state,owes,took_back,
                    unsure,elsewhere) VALUES (?,?,?,CAST(? AS text),?,'PRIVATE','PLANNED',false,false,false,false)
                """, item, workspace, problem, name, account);
        owner.update("""
                INSERT INTO send_intent(item_id,workspace_id,intent_key,by_session,kind,covers,parts,depends_on,seen,state)
                VALUES (?,?,?,?,'TELL',ARRAY[?],ARRAY[''],'{}',1,'SAVED')
                """, item, workspace, name, mentor, entry);
        // A comment about somebody else that can show words of the person. It never arrived, so no tool has to remove
        // it.
        owner.update("""
                INSERT INTO send_intent(item_id,workspace_id,intent_key,by_session,kind,covers,parts,depends_on,seen,
                    state,writer_account_ids) VALUES (?,?,?,?,'TELL','{}','{}','{}',1,'FAILED',ARRAY[?])
                """, item, workspace, "resting:" + name, "shared:" + item, account);
        owner.update("""
                INSERT INTO item_news(item_id,workspace_id,n,news_id,what,touches,stops,by_session)
                VALUES (?,?,?,?,'being said',ARRAY['entry:' || ?],'NEVER',?)
                """, item, workspace, account, name, entry, mentor);
        owner.update("""
                WITH m AS (INSERT INTO agreed_moment(id,workspace_id,destination,cause_id,due_at,delivered)
                    VALUES(gen_random_uuid(),?,'session','quiet',now()+interval '1 day',false) RETURNING id,workspace_id)
                INSERT INTO person_quiet(workspace_id,account_id,moment_id) SELECT workspace_id,?,id FROM m
                """, workspace, account);
        owner.update("INSERT INTO send_pass(item_id,workspace_id,sender,n) VALUES (?,?,?,1)", item, workspace, mentor);
        owner.update(
                "INSERT INTO session_item_read(item_id,workspace_id,session,n) VALUES (?,?,?,1)",
                item,
                workspace,
                mentor);
        owner.update(
                "INSERT INTO feedback_plan_ended_session(item_id,workspace_id,session) VALUES (?,?,?)",
                item,
                workspace,
                mentor);
        owner.update(
                "INSERT INTO session_person(workspace_id,session,subject) VALUES (?,?,?)",
                workspace,
                "shared:" + item,
                name);
        seeded.add(new SeededRow("item_news_head", Map.of("item_id", item)));
        seeded.add(new SeededRow("feedback_plan_problem", Map.of("problem_id", problem)));
        seeded.add(new SeededRow("session_person", Map.of("subject", name)));
        seeded.add(new SeededRow("feedback_plan", Map.of("problem_id", problem)));
        seeded.add(new SeededRow("send_intent", Map.of("intent_key", name)));
        seeded.add(new SeededRow("item_news", Map.of("news_id", name)));
        seeded.add(new SeededRow("send_pass", Map.of("sender", mentor)));
        seeded.add(new SeededRow("session_item_read", Map.of("session", mentor)));
        seeded.add(new SeededRow("feedback_plan_ended_session", Map.of("session", mentor)));
        seeded.add(new SeededRow("person_quiet", Map.of("account_id", account)));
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

    /** Returns the pull request that the workspace can index. */
    long seedGitHub(long user, long provider, long base) {
        long pullRequest = base + 4;
        row(
                "github.organization",
                "id",
                base,
                "native_id",
                base,
                "server_id",
                provider,
                "login",
                "shared-organization-" + base);
        row(
                "github.team",
                "id",
                base + 1,
                "native_id",
                base + 1,
                "server_id",
                provider,
                "organization_id",
                base,
                "slug",
                "shared-team-" + base);
        row(
                "github.repository",
                "id",
                base + 2,
                "native_id",
                base + 2,
                "server_id",
                provider,
                "organization_id",
                base,
                "name_with_owner",
                "shared/repository-" + base);
        row("github.organization_member", "organization_id", base, "user_id", user, "role", "MEMBER");
        row("github.team_member", "team_id", base + 1, "user_id", user, "role", "MEMBER");
        row("github.team_repository", "team_id", base + 1, "repository_id", base + 2, "permission", "READ");
        row("github.repository_collaborator", "repository_id", base + 2, "user_id", user, "permission", "READ");
        row(
                "github.milestone",
                "id",
                base + 3,
                "native_id",
                base + 3,
                "server_id",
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
                "github.pull_request",
                "id",
                pullRequest,
                "native_id",
                pullRequest,
                "server_id",
                provider,
                "repository_id",
                base + 2,
                "author_id",
                user,
                "merged_by_id",
                user,
                "closed_by_id",
                user,
                "number",
                1,
                "state",
                "OPEN",
                "title",
                CANARY,
                "body",
                CANARY,
                "rollup_sha",
                "a".repeat(40),
                "rollup_complete",
                false,
                "rollup_observed_at",
                Timestamp.from(Instant.EPOCH),
                "rollup_awaiting_approval",
                false);
        row(
                "github.status_check_rollup_context",
                "pull_request_id",
                pullRequest,
                "position",
                0,
                "kind",
                "CheckRun",
                "node_id",
                "CR_" + base,
                "name",
                CANARY,
                "status",
                "queued");
        row(
                "github.issue",
                "id",
                base + 10,
                "native_id",
                base + 10,
                "server_id",
                provider,
                "repository_id",
                base + 2,
                "author_id",
                user,
                "closed_by_id",
                user,
                "number",
                2,
                "state",
                "OPEN",
                "title",
                CANARY,
                "body",
                CANARY);
        row("github.issue_assignee", "issue_id", base + 10, "user_id", user);
        row("github.pull_request_assignee", "pull_request_id", pullRequest, "user_id", user);
        row("github.requested_reviewer", "pull_request_id", pullRequest, "user_id", user, "requested_by_id", user);
        row("github.requested_team", "pull_request_id", pullRequest, "team_id", base + 1, "requested_by_id", user);
        row(
                "github.comment",
                "id",
                base + 5,
                "native_id",
                base + 5,
                "server_id",
                provider,
                "issue_id",
                base + 10,
                "author_id",
                user,
                "body",
                CANARY);
        row(
                "github.review",
                "id",
                base + 6,
                "native_id",
                base + 6,
                "server_id",
                provider,
                "pull_request_id",
                pullRequest,
                "author_id",
                user,
                "state",
                "APPROVED",
                "body",
                CANARY);
        row(
                "github.review_thread",
                "id",
                base + 7,
                "native_id",
                base + 7,
                "server_id",
                provider,
                "pull_request_id",
                pullRequest,
                "resolved_by_id",
                user,
                "state",
                "RESOLVED");
        row(
                "github.review_comment",
                "id",
                base + 8,
                "native_id",
                base + 8,
                "server_id",
                provider,
                "pull_request_id",
                pullRequest,
                "review_id",
                base + 6,
                "thread_id",
                base + 7,
                "author_id",
                user,
                "body",
                CANARY);
        seedCommits(user, provider, base);
        return pullRequest;
    }

    /** Returns the merge request that the workspace can index. */
    long seedGitLab(long user, long provider, long base, long workspace, long connection) {
        row(
                "gitlab.group",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "id",
                base,
                "native_id",
                base,
                "server_id",
                provider,
                "full_path",
                "shared-group-" + base);
        for (String origin : List.of("INHERITED", "INVITED"))
            row("gitlab.group_member", "group_id", base, "user_id", user, "origin", origin, "access_level", "REPORTER");
        row(
                "gitlab.project",
                "id",
                base + 2,
                "native_id",
                base + 2,
                "server_id",
                provider,
                "group_id",
                base,
                "path_with_namespace",
                "shared-group-" + base + "/project");
        row("gitlab.project_member", "project_id", base + 2, "user_id", user, "origin", "DIRECT");
        row(
                "gitlab.milestone",
                "id",
                base + 3,
                "native_id",
                base + 3,
                "server_id",
                provider,
                "project_id",
                base + 2,
                "creator_id",
                user,
                "title",
                CANARY,
                "description",
                CANARY,
                "web_url",
                CANARY);
        row(
                "gitlab.issue",
                "id",
                base + 10,
                "native_id",
                base + 10,
                "server_id",
                provider,
                "project_id",
                base + 2,
                "iid",
                1,
                "state",
                "closed",
                "author_id",
                user,
                "closed_by_id",
                user,
                "title",
                CANARY,
                "description",
                CANARY,
                "web_url",
                CANARY);
        row(
                "gitlab.merge_request",
                "id",
                base + 4,
                "native_id",
                base + 4,
                "server_id",
                provider,
                "project_id",
                base + 2,
                "iid",
                1,
                "state",
                "merged",
                "author_id",
                user,
                "closed_by_id",
                user,
                "merge_user_id",
                user,
                "approved",
                true,
                "changes_requested",
                true,
                "title",
                CANARY,
                "description",
                CANARY,
                "web_url",
                CANARY,
                "head_pipeline_sha",
                "a".repeat(40),
                "head_pipeline_status",
                "failed",
                "head_pipeline_path",
                "/maps/-/pipelines/31",
                "head_pipeline_complete",
                true);
        row(
                "gitlab.pipeline_job",
                "merge_request_id",
                base + 4,
                "position",
                0,
                "native_id",
                base + 9,
                "name",
                CANARY,
                "status",
                "FAILED");
        row(
                "gitlab.pipeline_test_suite",
                "merge_request_id",
                base + 4,
                "position",
                0,
                "name",
                CANARY,
                "total",
                1,
                "passed",
                0,
                "failed",
                1,
                "skipped",
                0,
                "errors",
                0);
        row("gitlab.issue_assignee", "issue_id", base + 10, "user_id", user);
        row("gitlab.merge_request_assignee", "merge_request_id", base + 4, "user_id", user);
        row("gitlab.reviewer", "merge_request_id", base + 4, "user_id", user, "requested_by_id", user);
        row("gitlab.approval", "id", base + 6, "merge_request_id", base + 4, "user_id", user);
        row(
                "gitlab.discussion",
                "id",
                base + 7,
                "native_id",
                "discussion-" + base,
                "server_id",
                provider,
                "merge_request_id",
                base + 4,
                "resolved_by_id",
                user,
                "resolved",
                true);
        row(
                "gitlab.note",
                "id",
                base + 8,
                "native_id",
                base + 8,
                "server_id",
                provider,
                "merge_request_id",
                base + 4,
                "discussion_id",
                base + 7,
                "author_id",
                user,
                "body",
                CANARY);
        seedCommits(user, provider, base);
        return base + 4;
    }

    /** Commits of the repository {@code base + 2}, which every tool stores in the same tables. */
    private void seedCommits(long user, long server, long base) {
        row(
                "git.commit",
                "id",
                base + 9,
                "repository_id",
                base + 2,
                "sha",
                Long.toHexString(base).repeat(8).substring(0, 40),
                "message",
                CANARY,
                "message_body",
                CANARY);
        row(
                "git.actor",
                "id",
                base + 9,
                "repository_id",
                base + 2,
                "server_id",
                server,
                "name",
                CANARY,
                "email",
                CANARY);
        row(
                "git.actor_account",
                "server_id",
                server,
                "actor_id",
                base + 9,
                "user_id",
                user,
                "source",
                "HOST",
                "since",
                Timestamp.from(Instant.now()));
        for (String role : List.of("AUTHOR", "COMMITTER", "CO_AUTHOR")) {
            row(
                    "git.commit_actor",
                    "repository_id",
                    base + 2,
                    "commit_id",
                    base + 9,
                    "actor_id",
                    base + 9,
                    "role",
                    role,
                    "ordinal",
                    0);
        }
        // A commit of another author that the person only co-authored: its message is the author's text.
        row(
                "git.commit",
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
        row(
                "git.commit_actor",
                "repository_id",
                base + 2,
                "commit_id",
                base + 20,
                "actor_id",
                base + 9,
                "role",
                "CO_AUTHOR",
                "ordinal",
                1);
        row("git.commit_file", "commit_id", base + 9, "filename", CANARY, "change_type", "MODIFIED");
    }

    /** A monitored repository of the workspace whose last listing names the person as a reader. */
    void seedGitHubReader(long workspace, long connection, long provider, long readerNativeId, long base) {
        row(
                "github.connected_repository",
                "id",
                base,
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "server_id",
                provider,
                "name_with_owner",
                "readers/repository-" + base,
                "native_id",
                base);
        row(
                "github.repository_access",
                "workspace_id",
                workspace,
                "connected_repository_id",
                base,
                "server_id",
                provider,
                "reader_native_id",
                readerNativeId);
        seedGitHubPlanning(workspace, Long.toString(readerNativeId), base);
    }

    private void seedGitHubPlanning(long workspace, String subject, long base) {
        var repositoryKind = new ItemKind(ItemKind.GITHUB_REPOSITORY);
        long connection = WorkFixtures.active(workspace, repositoryKind);
        long repository = WorkFixtures.supply(workspace, connection, repositoryKind, Long.toString(base), null)
                .itemId();
        long discussion = WorkFixtures.supply(
                        workspace, connection, new ItemKind(ItemKind.GITHUB_DISCUSSION), "D" + base, repository)
                .itemId();
        long project = WorkFixtures.supply(
                        workspace, connection, new ItemKind(ItemKind.GITHUB_PROJECT), "P" + base, null)
                .itemId();
        long issue = WorkFixtures.supply(
                        workspace, connection, new ItemKind(ItemKind.GITHUB_ISSUE), Long.toString(base), repository)
                .itemId();
        row(
                "github.discussion",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "id",
                "D" + base,
                "item_id",
                discussion,
                "author_subject",
                subject,
                "title",
                CANARY,
                "body",
                CANARY);
        row(
                "github.discussion_comment",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "id",
                "C" + base,
                "item_id",
                discussion,
                "author_subject",
                subject,
                "body",
                CANARY);
        owner.update("""
                UPDATE github.discussion SET answer_id=?,chosen_by_subject=?,answer_chosen_at=now()
                WHERE workspace_id=? AND connection_id=? AND item_id=?
                """, "C" + base, subject, workspace, connection, discussion);
        row(
                "github.project",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "id",
                "P" + base,
                "item_id",
                project,
                "creator_subject",
                subject,
                "title",
                CANARY,
                "description",
                CANARY,
                "readme",
                CANARY);
        row(
                "github.project_status_update",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "id",
                "S" + base,
                "item_id",
                project,
                "creator_subject",
                subject,
                "body",
                CANARY);
        var seeder = new SchemaRowSeeder(owner);
        seeder.insert(
                "github.project_item",
                Map.of(
                        "workspace_id",
                        workspace,
                        "connection_id",
                        connection,
                        "id",
                        "M" + base,
                        "item_id",
                        project,
                        "member_item_id",
                        issue));
        seeder.insert(
                "github.project_field",
                Map.of(
                        "workspace_id",
                        workspace,
                        "connection_id",
                        connection,
                        "id",
                        "F" + base,
                        "item_id",
                        project,
                        "name",
                        "Note",
                        "data_type",
                        "TEXT"));
        row(
                "github.project_field_value",
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "id",
                "V" + base,
                "membership_id",
                "M" + base,
                "field_id",
                "F" + base,
                "creator_subject",
                subject,
                "text_value",
                CANARY);
    }

    /** A connected project of the workspace whose last listing names the person as a reader. */
    void seedGitLabReader(long workspace, long connection, long provider, long readerNativeId, long base) {
        row(
                "gitlab.connected_project",
                "id",
                base,
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "server_id",
                provider,
                "path_with_namespace",
                "readers/project-" + base,
                "native_id",
                base);
        row(
                "gitlab.project_access",
                "workspace_id",
                workspace,
                "connected_project_id",
                base,
                "server_id",
                provider,
                "reader_native_id",
                readerNativeId);
    }

    /** A dead GitHub delivery whose sender is the person with {@code githubUserId}. */
    void seedProviderEvent(long workspace, long server, long githubUserId, String login) {
        row(
                "provider_event",
                "workspace_id",
                workspace,
                "provider",
                "github",
                "subject",
                "github.acme.app.issues",
                "server_id",
                server,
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

    record FigmaFile(long workspace, long connection, long item, UUID app) {}

    FigmaFile seedFigma(long workspace, long provider, String subject) {
        UUID app = UUID.randomUUID();
        owner.update("""
                INSERT INTO integration_app(id,type,server_url,client_id,client_secret,scopes,version)
                VALUES (?,'FIGMA','https://www.figma.com',?,'sealed','file_metadata:read',1)
                """, app, app.toString());
        long connection = Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,origin,server_id,app_id)
                VALUES (?,'FIGMA',gen_random_uuid()::text,'ACTIVE',
                        jsonb_build_object('mode','FIGMA','oauthAppId',?::uuid,'providerAccountId','writer','folders',false),
                        'https://www.figma.com',?,?) RETURNING id
                """, Long.class, workspace, app, provider, app));
        long item = WorkFixtures.supply(workspace, connection, new ItemKind("figma.file"), "checkout", null)
                .itemId();
        UUID selection = UUID.randomUUID();
        owner.update("""
                INSERT INTO figma.selection(id,workspace_id,connection_id,scope,workspace_visible,name,synced_at)
                VALUES (?,?,?,'file:checkout',false,'Checkout',now())
                """, selection, workspace, connection);
        owner.update("""
                INSERT INTO figma.file(workspace_id,connection_id,item_id,selection_id,name,editor_type,version,
                                       reported_version,version_author_subject,comments_checked_at,last_touched_at,revision)
                VALUES (?,?,?,?,'Checkout','figma','native-version','native-version',?,now(),now(),1)
                """, workspace, connection, item, selection, subject);
        seeded.add(new SeededRow("figma.file", Map.of("item_id", item)));
        return new FigmaFile(workspace, connection, item, app);
    }

    void seedFigmaReader(FigmaFile file, long identity, String subject) {
        owner.update("""
                INSERT INTO figma.member_grant(id,workspace_id,connection_id,identity_id,app_id,lifecycle,revision,
                                               credentials_encrypted,key_version,state_hash)
                VALUES (gen_random_uuid(),?,?,?,?,1,1,decode('cafe','hex'),1,?)
                """, file.workspace(), file.connection(), identity, file.app(), CANARY);
        owner.update("""
                INSERT INTO figma.file_access(workspace_id,connection_id,item_id,identity_id,figma_user_id,expires_at)
                VALUES (?,?,?,?,?,now()+interval '15 minutes')
                """, file.workspace(), file.connection(), file.item(), identity, subject);
        seeded.add(new SeededRow(
                "figma.member_grant", Map.of("connection_id", file.connection(), "identity_id", identity)));
        seeded.add(new SeededRow("figma.file_access", Map.of("item_id", file.item(), "identity_id", identity)));
    }

    long seedOutline(long workspace, long connection, String subject, long identity, long collectionId) {
        String nativeCollection = UUID.randomUUID().toString();
        row(
                "outline.collection",
                "id",
                collectionId,
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "collection_id",
                nativeCollection,
                "state",
                "ENABLED",
                "sync_status",
                "COMPLETE");
        String documentId = UUID.randomUUID().toString();
        var document = WorkFixtures.supply(workspace, connection, new ItemKind(ItemKind.DOCUMENT), documentId, null);
        long mirror = generatedIdBase + seeded.size();
        row(
                "outline.document",
                "id",
                mirror,
                "item_id",
                document.itemId(),
                "workspace_id",
                workspace,
                "connection_id",
                connection,
                "document_id",
                documentId,
                "collection_id",
                nativeCollection,
                "outline_revision",
                3L,
                "reader_generation",
                1L,
                "reader_registration",
                collectionId,
                "created_by_subject",
                subject,
                "created_by_name",
                CANARY,
                "updated_by_subject",
                subject,
                "updated_by_name",
                CANARY,
                "title",
                TEAM_DOCUMENT,
                "slug",
                TEAM_DOCUMENT,
                "body_markdown",
                TEAM_DOCUMENT,
                "content_hash",
                TEAM_DOCUMENT);
        String group = "group-" + collectionId;
        outlineRow("outline.group", """
                INSERT INTO outline."group"(workspace_id, connection_id, group_id, name, synced_at)
                VALUES (?, ?, ?, 'Project team', now()) RETURNING id
                """, workspace, connection, group);
        outlineRow("outline.group_membership", """
                INSERT INTO outline.group_membership(workspace_id, connection_id, group_id, identity_id)
                VALUES (?, ?, ?, ?) RETURNING id
                """, workspace, connection, group, identity);
        outlineRow("outline.collection_membership", """
                INSERT INTO outline.collection_membership(workspace_id, connection_id, collection_id, identity_id, permission)
                VALUES (?, ?, ?, ?, 'read') RETURNING id
                """, workspace, connection, collectionId, identity);
        outlineRow("outline.document_user", """
                INSERT INTO outline.document_user(workspace_id, connection_id, document_id, identity_id, revision, checked_at, guest)
                VALUES (?, ?, ?, ?, 3, now(), false) RETURNING id
                """, workspace, connection, mirror, identity);
        outlineRow("outline.document_collaborator", """
                INSERT INTO outline.document_collaborator(workspace_id, connection_id, document_id, collaborator_subject)
                VALUES (?, ?, ?, ?) RETURNING id
                """, workspace, connection, mirror, subject);
        outlineRow(
                "outline.comment", """
                INSERT INTO outline.comment(workspace_id, connection_id, document_id, comment_id, author_subject, body,
                    anchor_text, created_at, updated_at, resolved_at, resolver_subject, reader_registration,
                    reader_generation, document_revision)
                VALUES (?, ?, ?, 'comment', ?, ?, ?, now(), now(), now(), ?, ?, 1, 3) RETURNING id
                """, workspace, connection, mirror, subject, CANARY, CANARY, subject, collectionId);
        outlineRow("outline.revision", """
                INSERT INTO outline.revision(workspace_id, connection_id, document_id, revision_id, author_subject,
                    created_at, reader_registration, reader_generation, document_revision)
                VALUES (?, ?, ?, 'revision', ?, now(), ?, 1, 3) RETURNING id
                """, workspace, connection, mirror, subject, collectionId);
        return document.itemId();
    }

    private void outlineRow(String table, String insert, Object... fields) {
        long id = Objects.requireNonNull(owner.queryForObject(insert, Long.class, fields));
        seeded.add(new SeededRow(table, Map.of("id", id)));
    }

    private void singletonAttribution(String table, String column, long account) {
        if (jdbc.update("UPDATE " + table + " SET " + column + "=? WHERE id=1", account) == 0) {
            row(table, "id", 1L, column, account);
            insertedSingletons.add(table);
        } else {
            seeded.add(new SeededRow(table, Map.of("id", 1L)));
        }
    }

    /** No database cleanup runs between test classes. Remove the instance settings that this fixture inserted. */
    void removeInsertedSingletons() {
        insertedSingletons.forEach(table -> owner.update("DELETE FROM " + table + " WHERE id=1"));
        insertedSingletons.clear();
    }

    private void row(String table, Object... fields) {
        Map<String, Object> values = new HashMap<>();
        for (int index = 0; index < fields.length; index += 2) {
            if (!(fields[index] instanceof String name))
                throw new IllegalArgumentException("A column name is required");
            values.put(name, fields[index + 1]);
        }
        var columns = jdbc.queryForList(
                "SELECT column_name,data_type FROM information_schema.columns WHERE table_schema=? AND table_name=?",
                table.contains(".") ? table.substring(0, table.indexOf('.')) : "public",
                table.substring(table.indexOf('.') + 1));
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
        } else if (OWNER_WRITE.contains(table)) {
            new SchemaRowSeeder(owner).insert(table, values);
        } else {
            rows.insert(table, values);
        }
        Map<String, Object> keys = new HashMap<>();
        for (String key : keyNames) keys.put(key, Objects.requireNonNull(values.get(key)));
        seeded.add(new SeededRow(table, Map.copyOf(keys)));
    }

    /** A Check about the person, the words they wrote, their answer and both sides of a dispute. */
    UUID seedDisputedCheck(Subject person) {
        long workspace = person.workspace();
        long account = person.account();
        UUID check = UUID.randomUUID();
        owner.update("""
                WITH workflow AS (
                    INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,created_at)
                    VALUES (?,'all-stores',1,repeat('a',64),'{"criteria.json":"{}"}',now())
                    RETURNING id,workspace_id,workflow_key
                ), question AS (
                    INSERT INTO reviews.criterion(workspace_id,workflow_key,answer_form,unit)
                    SELECT workspace_id,workflow_key,'MEASUREMENT','words' FROM workflow RETURNING id,workspace_id
                ), version AS (
                    INSERT INTO reviews.criterion_version(workspace_id,criterion_id,number,question,instructions)
                    SELECT workspace_id,id,1,'How many words?','Count the words.' FROM question
                    RETURNING id,criterion_id,workspace_id
                ), linked AS (
                    INSERT INTO reviews.workflow_version_criterion(
                        workspace_id,workflow_version_id,workflow_key,key,criterion_version_id,criterion_id,position)
                    SELECT w.workspace_id,w.id,w.workflow_key,'words',v.id,v.criterion_id,0 FROM workflow w CROSS JOIN version v
                    RETURNING *
                ), coverage AS (
                    INSERT INTO reviews.review_coverage(workspace_id,review_id,criterion_id,item_id,criterion_version_id,
                        workflow_version_id,item_version,complete)
                    SELECT l.workspace_id,r.review_id,l.criterion_id,r.item_id,l.criterion_version_id,
                        l.workflow_version_id,'version',true FROM linked l JOIN public.review_check r
                        ON r.workspace_id=l.workspace_id WHERE r.id=? RETURNING *
                )
                INSERT INTO reviews.review_check(id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,
                    item_version,answer_form,status,value,occurred_at)
                SELECT ?,workspace_id,review_id,criterion_id,criterion_version_id,item_id,item_version,
                    'MEASUREMENT','ANSWERED',1,now() FROM coverage
                """, workspace, person.result(), check);
        owner.update(
                "INSERT INTO reviews.check_person(workspace_id,check_id,account_id) VALUES (?,?,?)",
                workspace,
                check,
                account);
        owner.update("""
                INSERT INTO reviews.evaluator_output(workspace_id,check_id,criterion_version_id,position,evaluator,
                    account_id,status,value)
                SELECT workspace_id,id,criterion_version_id,0,'PERSON',?,'ANSWERED',value
                FROM reviews.review_check WHERE workspace_id=? AND id=?
                """, account, workspace, check);
        owner.update("""
                INSERT INTO reviews.dispute(id,workspace_id,check_id,about,reason,created_by_id,decision,
                    decision_reason,decided_by_id,decided_at)
                VALUES (gen_random_uuid(),?,?,'ANSWER',?,?,'STANDS',?,?,now())
                """, workspace, check, CANARY, account, CANARY, account);
        owner.update("""
                WITH quote AS (
                    INSERT INTO reviews.evidence(id,workspace_id,check_id,ordinal,kind,item_id,version,quote)
                    SELECT gen_random_uuid(),workspace_id,id,0,'LOCATION',item_id,item_version,?
                    FROM reviews.review_check WHERE workspace_id=? AND id=? RETURNING id,workspace_id
                )
                INSERT INTO reviews.evidence_person(workspace_id,evidence_id,account_id)
                SELECT workspace_id,id,? FROM quote
                """, CANARY, workspace, check, account);
        return check;
    }

    void assertDisputedCheckAnonymized(long workspace, UUID check) {
        assertThat(owner.queryForObject("""
                SELECT d.created_by_id IS NULL AND d.decided_by_id IS NULL AND d.reason IS NULL
                    AND d.decision_reason='[erased]' AND d.decision='STANDS'
                    AND o.account_id IS NULL AND o.value=1 AND e.quote IS NULL
                    AND NOT EXISTS (SELECT FROM reviews.check_person WHERE check_id=d.check_id)
                    AND NOT EXISTS (SELECT FROM reviews.evidence_person WHERE evidence_id=e.id)
                FROM reviews.dispute d JOIN reviews.evaluator_output o USING (workspace_id,check_id)
                    JOIN reviews.evidence e USING (workspace_id,check_id)
                WHERE d.workspace_id=? AND d.check_id=?
                """, Boolean.class, workspace, check)).isTrue();
    }

    /** What the person decided about a workflow as an administrator. */
    private void seedWorkflowDecision(Subject person) {
        seedWorkflowDecision(person.workspace(), person.account(), "all-stores");
    }

    /** A text that the person started and last saved as an administrator. */
    private void seedLearningVersion(Subject person) {
        Long entry = owner.queryForObject(
                "INSERT INTO learning_entry(workspace_id,type,key) VALUES (?,'PRACTICE',?) RETURNING id",
                Long.class,
                person.workspace(),
                "all-stores-" + person.account());
        owner.update(
                "INSERT INTO learning_entry_version(workspace_id,learning_entry_id,type,source,number,name,summary,created_by_id,"
                        + "updated_by_id) VALUES (?,?,'PRACTICE','PAGE',1,'Small changes','Why',?,?)",
                person.workspace(),
                entry,
                person.account(),
                person.account());
    }

    private void seedWorkflowDecision(long workspace, long account, String workflow) {
        owner.update(
                "INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision) VALUES (?,?,1)",
                workspace,
                workflow);
        owner.update(
                "INSERT INTO workflow_decision(workspace_id,workflow_key,revision,changed_at,admin_id,setting)"
                        + " VALUES (?,?,1,now(),?,'{}')",
                workspace,
                workflow,
                account);
    }

    /** What an administrator left while they worked on a workflow: a decision, and a case with a file and a session. */
    void seedWorkflowWork(long account, long workspace, PersonIdentity author, ObjectMapper mapper) {
        String workflow = "restored-" + account;
        seedWorkflowDecision(workspace, account, workflow);
        UUID saved = seedCaseOf(account, workspace, author, mapper);
        UUID session = UUID.randomUUID();
        owner.update("""
                INSERT INTO workflow_conversation(id,workspace_id,account_id,workflow_key,case_id,created_at,stopped)
                VALUES (?,?,?,?,?,now(),false)
                """, session, workspace, account, workflow, saved);
        seeded.add(new SeededRow("workflow_decision", Map.of("workflow_key", workflow)));
        seeded.add(new SeededRow("evaluation_case", Map.of("id", saved)));
        seeded.add(new SeededRow("workflow_conversation", Map.of("id", session)));
    }

    private List<String> strings(String sql, Object... arguments) {
        return jdbc.query(sql, (result, index) -> Objects.requireNonNull(result.getString(1)), arguments);
    }

    List<List<String>> snapshot() {
        return seeded.stream().map(this::read).toList();
    }

    private List<String> read(SeededRow row) {
        // The unbound application role cannot see protected rows, and the check must see what an erasure left.
        return owner.query(
                "SELECT to_jsonb(t)::text FROM \"" + row.table().replace(".", "\".\"") + "\" t WHERE "
                        + whereKeys(row.keys()),
                (result, index) -> Objects.requireNonNull(result.getString(1)),
                row.keys().values().toArray());
    }

    /** The condition that finds a row by {@code keys}, whose values are its arguments in the same order. */
    static String whereKeys(Map<String, Object> keys) {
        return keys.keySet().stream().map(key -> "\"" + key + "\"=?").collect(Collectors.joining(" AND "));
    }

    /** The seeded rows of tables that the application role reads. */
    List<HeldRow> held() {
        return seeded.stream()
                .map(row -> new HeldRow(
                        row.table(),
                        row.keys(),
                        jdbc.queryForMap(
                                "SELECT * FROM " + row.table() + " WHERE " + whereKeys(row.keys()),
                                row.keys().values().toArray())))
                .toList();
    }

    /** What is left now of the rows that were seeded in the table. */
    List<JsonNode> left(String table, ObjectMapper mapper) {
        return seeded.stream()
                .filter(row -> row.table().equals(table))
                .flatMap(row -> read(row).stream())
                .map(mapper::readTree)
                .toList();
    }

    /** A saved case with one file, about work that no erased person takes part in. */
    UUID seedCaseOf(long account, long workspace, PersonIdentity author, ObjectMapper mapper) {
        var kind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long item = WorkFixtures.supply(
                        workspace, WorkFixtures.active(workspace, kind), kind, Long.toString(System.nanoTime()), null)
                .itemId();
        var none = List.of();
        var dependencies = Map.of(
                "kind",
                kind.value(),
                "roles",
                List.of(author),
                "identities",
                none,
                "repositories",
                none,
                "writers",
                none,
                "discussion",
                none,
                "sourceRepositories",
                none,
                "limitations",
                none);
        UUID saved = UUID.randomUUID();
        owner.update("""
                INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies,note,note_edited_at)
                VALUES(?,?,?,?,'version',now(),CAST(? AS jsonb),'kept note',now())
                """, saved, workspace, account, item, mapper.writeValueAsString(dependencies));
        return saved;
    }

    /** The saved cases of the account that still have their note. */
    List<@Nullable UUID> completeCasesOf(long account) {
        return owner.queryForList("""
                SELECT c.id FROM evaluation_case c
                WHERE c.account_id=? AND c.note='kept note'
                """, UUID.class, account);
    }

    void assertNoPersonalContentOrReferences(long account, ObjectMapper mapper) {
        for (var row : seeded) {
            var remaining = read(row);
            if (Set.of(
                            "agreed_moment",
                            "figma.member_grant",
                            "figma.file_access",
                            "outline.document_user",
                            "outline.group_membership",
                            "outline.collection_membership",
                            "outline.document_collaborator")
                    .contains(row.table()))
                assertThat(remaining).as("erased %s", row.table()).isEmpty();
            if (Set.of("outline.comment", "outline.revision", "outline.collection", "outline.group", "outline.document")
                    .contains(row.table()))
                assertThat(remaining).as("kept %s", row.table()).hasSize(1);
            if (row.table().equals("connection")) {
                var paused = mapper.readTree(remaining.getFirst());
                assertThat(paused.path("paused_at").isNull()).isFalse();
                assertThat(paused.path("paused_by").isNull()).isTrue();
            }
            if (row.table().equals("figma.file")) {
                var file = mapper.readTree(remaining.getFirst());
                assertThat(file.path("version_author_subject").isNull()).isTrue();
                assertThat(file.path("version").asString()).isEqualTo("native-version");
            }
            if (Set.of("review_target", "run_event", "artifact_dependency").contains(row.table()))
                assertThat(remaining).as("erased %s", row.table()).isEmpty();
            if (row.table().equals("artifact")) {
                assertThat(remaining).singleElement().satisfies(json -> {
                    var artifact = mapper.readTree(json);
                    assertThat(artifact.path("state").asString()).isEqualTo("deleted");
                    assertThat(artifact.path("metadata").isNull()).isTrue();
                    assertThat(artifact.path("object_version").isNull()).isTrue();
                });
            }
            if (row.table().equals("comment_placement"))
                assertThat(remaining).as("erased comment").isEmpty();
            if (row.table().equals("board_feedback"))
                assertThat(remaining)
                        .as("feedback that rests on an erased version")
                        .isEmpty();
            // The content of a file is binary, so the canary below does not find a kept one.
            if (row.table().equals("evaluation_case") || row.table().equals("workflow_conversation"))
                assertThat(remaining).as("erased %s", row.table()).isEmpty();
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
                    for (String link : List.of("source_id", "payer_account_id")) {
                        assertThat(data.path(link).isNull()).as(link).isTrue();
                    }
                }
                if (row.table().equals("outline.comment")) {
                    assertThat(data.path("comment_id").asString()).isEqualTo("comment");
                    for (String field : List.of("author_subject", "body", "anchor_text", "resolver_subject"))
                        assertThat(data.path(field).isNull())
                                .as("erased comment field %s", field)
                                .isTrue();
                }
                if (row.table().equals("outline.revision")) {
                    assertThat(data.path("revision_id").asString()).isEqualTo("revision");
                    assertThat(data.path("author_subject").isNull()).isTrue();
                }
                if (row.table().equals("outline.document")) {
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
                }
                if (row.table().equals("person_data_request")) {
                    assertThat(data.path("scope_json").isNull()).isTrue();
                    assertThat(data.path("selections_json").isNull()).isTrue();
                    var receipts = mapper.readTree(data.path("completed_json").asString());
                    receipts.properties()
                            .forEach(step -> assertThat(step.getValue()
                                            .path("administratorAccountId")
                                            .asLong(-1))
                                    .isNotEqualTo(account));
                }
                // A composite key also names the organization, which stays with the row.
                var references = strings("""
                        SELECT a.attname FROM pg_constraint c
                        CROSS JOIN LATERAL unnest(c.conkey, c.confkey) AS fields(source_column, target_column)
                        JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=fields.source_column
                        JOIN pg_attribute person ON person.attrelid=c.confrelid AND person.attnum=fields.target_column
                        WHERE c.contype='f' AND c.conrelid=CAST(? AS regclass)
                            AND c.confrelid IN ('account'::regclass,'provider_user'::regclass) AND person.attname='id'
                        """, row.table());
                for (String reference : references) {
                    if (row.table().equals("agent_action")
                            && reference.equals("subject_account_id")
                            && data.path("payload").path("kind").asString().equals("ROLE_CHANGED")) {
                        assertThat(data.path(reference).asLong(-1))
                                .as("the retained notice belongs to another recipient")
                                .isNotEqualTo(account);
                        for (String field : List.of("accountId", "actorAccountId")) {
                            assertThat(data.path("payload")
                                            .path("event")
                                            .path("change")
                                            .path(field)
                                            .asLong(-1))
                                    .as("the retained notice has no erased %s", field)
                                    .isNotEqualTo(account);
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
