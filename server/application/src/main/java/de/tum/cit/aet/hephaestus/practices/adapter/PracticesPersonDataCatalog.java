package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonConversationCopySource;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.advice.AdviceRedaction;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackResultErasure;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.practices.spi.AdviceStaleCause;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
// The stores delete the person's results and feedback through RESULT_IDS and FEEDBACK_IDS, and the result step also the
// feedback composed after the admission. A basis row names the developer of its feedback
// (sfk_feedback_basis_feedback_person).
// The copied identities of a review item and of feedback are deleted by CopiedIdentityPersonDataStore, and with their
// review item or feedback.
@ErasesColumns({
    "result.person_account_id",
    "feedback.person_account_id",
    "feedback_basis.person_account_id",
    "review_item_copied_identity.subject",
    "feedback_copied_identity.subject",
    "work_copy_generation.account_id"
})
@PersonDataStores({
    "practice_version",
    "feedback_response",
    "card_command",
    "feedback_thread_resolution",
    "feedback_thread_resolution_actor",
    "feedback_copy",
    "work_copy_generation",
    "slack_reply_deletion",
    "feedback_basis",
    "feedback_decision",
    "feedback",
    "feedback_copied_identity",
    "result_mark",
    "review_item_copied_identity",
    "review_item",
    "problem",
    "problem_lineage",
    "result",
    "result_mark_created_actor",
    "result_mark_removed_actor",
    "feedback_decision_actor",
    "trial",
    "review",
    "review_batch",
    "review_schedule"
})
public class PracticesPersonDataCatalog
        implements PersonDataCatalog, PersonConversationCopySource, AccountErasureContributor {
    private static final String THREAD_RESOLUTION_COLUMNS =
            "id,workspace_id,item_id,thread_ref,copy_id,resolved,state,generation,actor,provider,reopens,"
                    + "resolve_written,stop_reason,changed_at";

    /** Whether a job that copied the person made the review item {@code m}, or a result that its capture copied. */
    private static final String FROM_COPYING_JOB = "(m.job_id=ANY(:derivedJobs) OR EXISTS(SELECT 1 FROM"
            + " jsonb_array_elements_text(COALESCE(m.detail->'custody'->'sourceJobIds','[]'::jsonb)) source(value)"
            + " WHERE source.value::uuid=ANY(:derivedJobs)))";

    /**
     * Whether the review item {@code m} copied the person's words. Its own copied identities decide: they are recorded
     * when the result is admitted, with the people of every earlier result that the capture copied. The job's receipt
     * gains more people afterwards, when the feedback's composition reads the developer's earlier results, so it would
     * name people whom this result never read. Without a complete record, the jobs decide, and the item goes when one of
     * them copied the person.
     */
    private static final String COPIED_THE_PERSON =
            "((m.workspace_id,m.review_id,m.practice_id,m.item_id) IN(SELECT copy.workspace_id,copy.review_id,"
                    + "copy.practice_id,copy.item_id FROM jsonb_array_elements(CAST(:copies AS jsonb)) person"
                    + " JOIN review_item_copied_identity copy ON " + CopiedIdentityMatch.PERSON
                    + ") OR ((m.detail->'custody'->>'complete') IS DISTINCT FROM 'true' AND " + FROM_COPYING_JOB + "))";

    // Migrated review IDs preserve producer job IDs after runtime retention removes the job pointer.
    private static final String RESULT_IDS =
            "SELECT id FROM result WHERE person_account_id=:account OR (evidence_version="
                    + Result.MIGRATED_EVIDENCE_VERSION
                    + " AND review_id=ANY(:derivedJobs))"
                    + " OR id IN(SELECT m.result_id FROM review_item m WHERE m.result_id IS NOT NULL AND "
                    + COPIED_THE_PERSON + ")";

    // The results whose job copied the person. Advice keeps no record of the people whose words it copied, so the
    // advice on each of these results goes, also when the result itself stays. Feedback without a complete record of
    // its own goes by the same rule (FEEDBACK_IDS_OF_COPIES).
    private static final String RESULT_IDS_OF_COPYING_JOBS =
            "SELECT m.result_id FROM review_item m WHERE m.result_id IS NOT NULL AND " + FROM_COPYING_JOB;

    /**
     * The feedback whose composition read the person's words: the people that its record names decide. Feedback
     * without a complete record also goes when the job of a result that it cites copied the person.
     */
    private static final String FEEDBACK_IDS_OF_COPIES = "SELECT copy.feedback_id FROM"
            + " jsonb_array_elements(CAST(:copies AS jsonb)) person JOIN feedback_copied_identity copy ON "
            + CopiedIdentityMatch.PERSON
            + " UNION SELECT b.feedback_id FROM feedback_basis b JOIN feedback f ON f.id=b.feedback_id"
            + " AND f.workspace_id=b.workspace_id WHERE NOT f.copied_identities_recorded AND b.result_id IN("
            + RESULT_IDS_OF_COPYING_JOBS + ")";

    /** Replaces an erased administrator's words where a constraint needs text; guard_feedback_history admits it. */
    private static final String REDACTED = "'Erased administrator text'";

    private static final String FEEDBACK_IDS =
            "SELECT id FROM feedback WHERE person_account_id=:account OR id IN(SELECT feedback_id FROM feedback_basis WHERE"
                    + " result_id IN(" + RESULT_IDS + ")) OR id IN(" + FEEDBACK_IDS_OF_COPIES + ")";
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final FeedbackCopyCleanupCustody custody;
    private final PersonFeedbackAnswerRedaction answers;
    private final PersonConversationReplies replies;
    private final PersonIdentityResolver identities;
    private final ScanReportService reports;
    private final AdviceRedaction advice;
    private final FeedbackResultErasure lateFeedback;
    private final ObjectProvider<SlackReplyDeletion> slackReplyDeletion;

    @Override
    public void eraseAccount(long accountId) {
        jdbc.update("DELETE FROM work_copy_generation WHERE account_id = :account", Map.of("account", accountId));
    }

    @Override
    public List<ConversationCopy> conversationCopies(PersonScope person) {
        var selected = contributors().stream()
                .filter(s -> s.store().equals("feedback_copy"))
                .findFirst()
                .orElseThrow()
                .select(person);
        if (selected.rows().isEmpty()) return List.of();
        return jdbc.query(
                """
                SELECT DISTINCT c.workspace_id,c.conversation_entry_id FROM feedback_copy c
                WHERE c.conversation_entry_id IS NOT NULL AND EXISTS(SELECT 1 FROM jsonb_populate_recordset(NULL::feedback_copy,CAST(:keys AS jsonb)) s WHERE s.id=c.id AND s.workspace_id=c.workspace_id)
                ORDER BY c.workspace_id,c.conversation_entry_id
                """,
                Map.of(
                        "keys",
                        mapper.writeValueAsString(selected.rows().stream()
                                .map(PersonDataSelection.RowKey::columns)
                                .toList())),
                (rs, n) -> new ConversationCopy(rs.getLong(1), rs.getObject(2, UUID.class)));
    }

    @Override
    public List<PersonDataContributor> contributors() {
        var copies = new ExternalFeedbackPersonDataStore(
                custody,
                answers,
                replies,
                jdbc,
                mapper,
                identities,
                "feedback_copy",
                "feedback_copy",
                "t.feedback_id IN(" + FEEDBACK_IDS + ")",
                "id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,stop_reason,last_error,state,write_started_at,write_sent_at,write_key,write_marker,external_ref,thread_ref,external_url,conversation_turn_id,conversation_entry_id,created_at,posted_at",
                "id,workspace_id",
                "",
                -210);
        return List.<PersonDataContributor>of(
                        new LiveJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "work_copy_generation",
                                "work_copy_generation",
                                "t.account_id=:account",
                                "workspace_id,copy_lane,last_generation",
                                "workspace_id,copy_lane",
                                "",
                                -211),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "practice_version",
                                "practice_version",
                                "t.created_by_account_id=:account",
                                "id,workspace_id,practice_id,number,name,created_by_account_id,created_at",
                                "id,workspace_id",
                                "created_by_account_id=NULL",
                                400),
                        // A trial that read the person's work, or evidence derived from their copies, loses its
                        // report: the report cites that work (ADR 0118). Its memberships go with the review_item store.
                        // The report holds every developer's outcome, so a person export names the trial without it.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "trial",
                                "review",
                                "t.origin='TRIAL' AND t.report IS NOT NULL AND EXISTS(SELECT 1 FROM review_item m WHERE"
                                        + " m.workspace_id=t.workspace_id AND m.review_id=t.id"
                                        + " AND (m.detail->>'developerId'=CAST(:account AS text) OR "
                                        + COPIED_THE_PERSON + "))",
                                "id,workspace_id,status,created_at,completed_at",
                                "id,workspace_id",
                                "report=NULL",
                                -181),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review",
                                "review",
                                "t.requested_by_id=:account",
                                "id,workspace_id,kind,origin,requested_by_id,created_at,ordered_at,completed_at",
                                "id,workspace_id",
                                "requested_by_id=NULL",
                                -180),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review_batch",
                                "review_batch",
                                "t.requested_by_account_id=:account OR t.confirmed_by_account_id=:account",
                                "id,workspace_id,kind,origin,status,requested_by_account_id,confirmed_by_account_id,created_at,started_at,finished_at",
                                "id,workspace_id",
                                "version=version+1,requested_by_account_id=CASE WHEN requested_by_account_id=:account"
                                        + " THEN NULL ELSE requested_by_account_id END,confirmed_by_account_id=CASE WHEN"
                                        + " confirmed_by_account_id=:account THEN NULL ELSE confirmed_by_account_id END",
                                -180),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review_schedule",
                                "review_schedule",
                                "t.created_by_account_id=:account",
                                "id,workspace_id,kind,cadence,enabled,created_by_account_id,created_at,last_run_at,next_run_at",
                                "id,workspace_id",
                                "created_by_account_id=NULL",
                                -180),
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "feedback_response",
                                "feedback_response",
                                "t.feedback_id IN(" + FEEDBACK_IDS + ")",
                                "id,workspace_id,feedback_id,resolution,usefulness,comment,created_at",
                                "id,workspace_id",
                                "",
                                -220),
                        // A command the person confirmed on the card of their practice feedback.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "card_command",
                                "card_command",
                                "t.feedback_id IN(" + FEEDBACK_IDS + ") OR t.copy_feedback_id IN(" + FEEDBACK_IDS + ")",
                                "operation_id,workspace_id,feedback_id,copy_feedback_id,command,state,reason,confirmed_at,settled_at",
                                "operation_id,workspace_id",
                                "",
                                -221),
                        // A thread resolution goes with the developer's copy.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "feedback_thread_resolution",
                                "feedback_thread_resolution",
                                "t.copy_id IN(SELECT id FROM feedback_copy WHERE feedback_id IN(" + FEEDBACK_IDS + "))",
                                THREAD_RESOLUTION_COLUMNS,
                                "id,workspace_id",
                                "",
                                -215) {
                            // A resolution of another developer's feedback, which copied the person's data, is that
                            // developer's: a person export names it by its keys alone.
                            @Override
                            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                                long account = Objects.requireNonNullElse(frozenScope.accountId(), -1L);
                                String full = Arrays.stream(THREAD_RESOLUTION_COLUMNS.split(","))
                                        .map(column -> "'" + column + "',t." + column)
                                        .collect(Collectors.joining(",", "jsonb_build_object(", ")"));
                                return querySelected(
                                                "(CASE WHEN EXISTS(SELECT 1 FROM feedback_copy c JOIN feedback f ON"
                                                        + " f.id=c.feedback_id AND f.workspace_id=c.workspace_id WHERE"
                                                        + " c.id=t.copy_id AND f.person_account_id=" + account
                                                        + ") THEN "
                                                        + full
                                                        + " ELSE jsonb_build_object('id',t.id,'workspace_id',"
                                                        + "t.workspace_id) END)::text",
                                                "feedback_thread_resolution t",
                                                selection)
                                        .stream()
                                        .sorted(Comparator.comparing(
                                                row -> row.path("id").asString()))
                                        .toList();
                            }
                        },
                        // Its actor is the connection's provider account: with a personal token, a person. Only the
                        // account id goes, so Hephaestus still knows its resolution of the thread of another developer.
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "feedback_thread_resolution_actor",
                                "feedback_thread_resolution",
                                "t.actor IN(SELECT i.provider_user_key FROM identity i JOIN identity_provider p"
                                        + " ON p.id=i.provider_id WHERE i.account_id=:account AND p.type=t.provider)",
                                "id,workspace_id,item_id,thread_ref,actor,provider",
                                "id,workspace_id",
                                "actor=NULL",
                                -216),
                        new SlackReplyDeletionPersonDataStore(copies, slackReplyDeletion),
                        copies,
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "feedback_basis",
                                "feedback_basis",
                                "t.feedback_id IN(" + FEEDBACK_IDS + ")",
                                "id,workspace_id,feedback_id,person_account_id,result_id,problem_id,ordinal",
                                "id,workspace_id",
                                "",
                                -200),
                        // After the feedback: a withdrawal hides its feedback's text, also from a new account export,
                        // so it
                        // never goes in a commit before its feedback. The feedback step deletes these rows (ON DELETE
                        // CASCADE); this step exports them and counts them.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "feedback_decision",
                                "feedback_decision",
                                "t.feedback_id IN(" + FEEDBACK_IDS + ")",
                                "id,workspace_id,feedback_id,action,actor_account_id,reason,note,content_digest,decided_at",
                                "id,workspace_id",
                                "",
                                -179) {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                super.erase(selection, frozenScope);
                                return selection.rows().size();
                            }
                        },
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "feedback",
                                "feedback",
                                "t.id IN(" + FEEDBACK_IDS + ")",
                                "id,workspace_id,review_id,item_id,person_account_id,destination,state,stop_reason,body,replaces_id,created_at,delivered_at,checks,composition",
                                "id,workspace_id",
                                "",
                                -180),
                        // Deleting the feedback deletes these rows (ON DELETE CASCADE); this step exports them.
                        new CopiedIdentityPersonDataStore(
                                jdbc, mapper, identities, "feedback_copied_identity", "feedback_id", 990),
                        // Last, after every store whose rows a copy authorizes: the copies that remain stay with
                        // their review items until then. A review item that an earlier store deletes takes its copies
                        // with it through the cascade, as its detail list did before the copies had their own table.
                        new CopiedIdentityPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "review_item_copied_identity",
                                "review_id,practice_id,item_id",
                                1000),
                        new ScanReportReferencePersonDataStore(
                                reports,
                                jdbc,
                                mapper,
                                identities,
                                "review_item",
                                "review_item",
                                "t.result_id IN(" + RESULT_IDS
                                        + ") OR EXISTS(SELECT 1 FROM review_item m WHERE"
                                        + " (m.workspace_id,m.review_id,m.practice_id,m.item_id)="
                                        + "(t.workspace_id,t.review_id,t.practice_id,t.item_id) AND "
                                        + COPIED_THE_PERSON + ")",
                                "workspace_id,review_id,practice_id,item_id,item_version,state,result_id,job_id,attempted_at,reason,detail,staged_attempt",
                                "workspace_id,review_id,practice_id,item_id",
                                "",
                                -175),
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "result_mark",
                                "result_mark",
                                "t.result_id IN(" + RESULT_IDS + ")",
                                "id,workspace_id,result_id,kind,reason,created_by_id,created_at,removed_by_id,removed_at,removal_reason",
                                "id,workspace_id",
                                "",
                                -170),
                        // Lineage compares two results; it goes with either one.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "problem_lineage",
                                "problem_lineage",
                                "t.result_id IN(" + RESULT_IDS + ") OR t.prior_result_id IN(" + RESULT_IDS + ")",
                                "id,workspace_id,result_id,prior_result_id,problem_id,prior_problem_id,comparison,recorded_at",
                                "id,workspace_id",
                                "",
                                -160),
                        // Deleting a result deletes its problems (ON DELETE CASCADE) in the same commit.
                        // This step runs after the review items, which name whose words a result copied. A history read
                        // refuses each result that an active erasure froze here until the erasure completes, so a stop
                        // between the two steps opens nothing (PersonProcessingSuppression.suppressedResults, #5223).
                        // A deferred constraint requires a NOT_MET result to keep a problem. Each step commits on its
                        // own, so a problem step that ran before this one could never commit.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "result",
                                "result",
                                "t.id IN(" + RESULT_IDS + ")",
                                "id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_version,person_account_id,outcome,summary,explanation,severity,evidence,example,coverage,evidence_version,recorded_at,ended_at,end_reason",
                                "id,workspace_id",
                                "",
                                -150) {
                            // In this step's transaction, before the delete: feedback and advice written from these
                            // results, also after the request was admitted, go with them (#5350, ADR 0160). Feedback
                            // that copied the person goes too when its results stay, and so does the advice on a result
                            // that stays but whose job copied the person. The step's count includes that feedback,
                            // because no feedback step selected it.
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                Map<Long, Set<UUID>> deleted = new TreeMap<>();
                                for (var row : selection.rows())
                                    ids(
                                                    deleted,
                                                    Long.parseLong(Objects.requireNonNull(
                                                            row.columns().get("workspace_id"))))
                                            .add(UUID.fromString(Objects.requireNonNull(
                                                    row.columns().get("id"))));
                                Map<Long, Set<UUID>> sources = new TreeMap<>();
                                deleted.forEach((workspace, results) ->
                                        ids(sources, workspace).addAll(results));
                                var parameters = bindings(frozenScope);
                                jdbc.query(
                                        "SELECT r.workspace_id,r.id FROM result r WHERE r.id IN("
                                                + RESULT_IDS_OF_COPYING_JOBS + ")",
                                        parameters,
                                        row -> {
                                            ids(sources, row.getLong(1))
                                                    .add(Objects.requireNonNull(row.getObject(2, UUID.class)));
                                        });
                                sources.forEach(lateFeedback::lockResults);
                                Map<Long, Set<UUID>> copying = new TreeMap<>();
                                deleted.keySet().forEach(workspace -> ids(copying, workspace));
                                jdbc.query(
                                        "SELECT f.workspace_id,f.id FROM feedback f WHERE f.id IN("
                                                + FEEDBACK_IDS_OF_COPIES + ")",
                                        parameters,
                                        row -> {
                                            ids(copying, row.getLong(1))
                                                    .add(Objects.requireNonNull(row.getObject(2, UUID.class)));
                                        });
                                long late = 0;
                                for (var group : copying.entrySet())
                                    late += lateFeedback.delete(
                                            group.getKey(),
                                            deleted.getOrDefault(group.getKey(), Set.of()),
                                            group.getValue());
                                sources.forEach((workspace, results) ->
                                        advice.beforeResultsDeleted(workspace, results, AdviceStaleCause.ERASURE));
                                return late + super.erase(selection, frozenScope);
                            }
                        },
                        // Exported on its own; the result step has already deleted these rows.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                identities,
                                "problem",
                                "problem",
                                "t.result_id IN(" + RESULT_IDS + ")",
                                "id,workspace_id,result_id,position,key,severity,summary,explanation,citations,basis,next_step,identity",
                                "id,workspace_id",
                                "",
                                -149) {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                super.erase(selection, frozenScope);
                                return selection.rows().size();
                            }
                        },
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "result_mark_created_actor",
                                "result_mark",
                                "t.created_by_id=:account",
                                "id,workspace_id,result_id,created_by_id,created_at,reason",
                                "id,workspace_id",
                                "created_by_id=NULL,reason=" + REDACTED,
                                -180),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "result_mark_removed_actor",
                                "result_mark",
                                "t.removed_by_id=:account",
                                "id,workspace_id,result_id,removed_by_id,removed_at,removal_reason",
                                "id,workspace_id",
                                // ck_result_mark_removed keeps removed_at and removal_reason set together.
                                "removed_by_id=NULL,removal_reason=CASE WHEN removal_reason IS NULL THEN NULL ELSE "
                                        + REDACTED + " END",
                                -180),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "feedback_decision_actor",
                                "feedback_decision",
                                "t.actor_account_id=:account",
                                "id,workspace_id,feedback_id,action,actor_account_id,reason,note,content_digest,decided_at",
                                "id,workspace_id",
                                // guard_feedback_history admits exactly this redaction of an append-only row.
                                "actor_account_id=NULL,note=NULL,reason=CASE WHEN reason IS NULL THEN NULL ELSE "
                                        + REDACTED + " END",
                                -180))
                .stream()
                .map(store ->
                        (PersonDataContributor) new CapturedPersonDataContributor(store, identities, jdbc, mapper))
                .toList();
    }

    private static Set<UUID> ids(Map<Long, Set<UUID>> byWorkspace, long workspaceId) {
        return byWorkspace.computeIfAbsent(workspaceId, workspace -> new LinkedHashSet<>());
    }
}
