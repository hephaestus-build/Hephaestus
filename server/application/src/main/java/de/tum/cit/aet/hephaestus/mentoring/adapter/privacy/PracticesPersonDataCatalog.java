package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationCopySource;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.ai.contract.PersonalConversations;
import de.tum.cit.aet.hephaestus.mentoring.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.mentoring.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackResultErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.spi.MigratedProofText;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@Order(1) // The account step clears work copies and review feedback before personal goals.
// The stores delete the person's results and feedback through RESULT_IDS and FEEDBACK_IDS, and the result step also the
// feedback composed after the admission. A basis row names the developer of its feedback
// (sfk_text_source_feedback_person).
// The copied identities of a review item and of feedback are deleted by CopiedIdentityPersonDataStore, and with their
// review item or feedback.
@ErasesColumns({
    "result.about_account_id",
    "problem.about_account_id",
    "feedback.person_account_id",
    "text_source.person_account_id",
    "review_item_copied_identity.subject",
    "feedback_copied_identity.subject",
    "feedback_copy_location.person_account_id",
    "feedback_copy_location.subject",
    "work_copy_generation.account_id",
    "review_feedback.account_id"
})
@PersonDataStores(
        value = {
            "feedback_response",
            "card_command",
            "feedback_thread_resolution",
            "feedback_copy",
            "work_copy_generation",
            "review_feedback",
            "feedback_copy_location",
            "slack_reply_deletion",
            "feedback_basis",
            "feedback_decision",
            "feedback",
            "feedback_copied_identity",
            "result_mark",
            "review_item_copied_identity",
            "review_item",
            "result",
            "problem",
            "migrated_result_text",
            "result_mark_created_actor",
            "result_mark_removed_actor",
            "feedback_decision_actor",
            "trial",
            "review",
            "review_batch",
            "review_schedule"
        },
        dependents = {
            @PersonDataStores.Dependent(table = "sighting", store = "result"),
            @PersonDataStores.Dependent(table = "evidence", store = "result")
        })
public class PracticesPersonDataCatalog
        implements PersonDataCatalog.MentorStores,
                PersonConversationCopySource,
                PersonalConversations,
                MentorAccountErasure {
    private static final String THREAD_RESOLUTION_COLUMNS =
            "id,workspace_id,item_id,thread_ref,copy_id,resolved,state,generation,actor,provider,"
                    + "resolve_written,stop_reason,changed_at";

    /** Whether a sighting {@code s} of the result {@code result} meets the condition, seen or not. */
    private static String aSightingOf(String result, String condition) {
        return "EXISTS(SELECT 1 FROM sighting s WHERE s.workspace_id=" + result + ".workspace_id AND s.result_id="
                + result + ".id AND " + condition + ")";
    }

    /** Whether a quote {@code e} of the result {@code result} meets the condition. */
    private static String aQuoteOf(String result, String condition) {
        return "EXISTS(SELECT 1 FROM evidence e WHERE e.workspace_id=" + result + ".workspace_id AND e.result_id="
                + result + ".id AND " + condition + ")";
    }

    /**
     * Whether the result {@code result} repeats one of {@code names}: in its own text, in a sighting, in the key of a
     * problem that it says something about, or in a quote. OFFSET 0 keeps PostgreSQL from reading the text of every
     * sighting or quote once instead.
     */
    private static String resultHolds(String names) {
        return "(" + SearchedText.RESULT.holds("result", names) + " OR "
                + aSightingOf(
                        "result",
                        "(" + SearchedText.SIGHTING.holds("s", names)
                                + " OR EXISTS(SELECT 1 FROM problem p WHERE p.workspace_id=s.workspace_id"
                                + " AND p.id=s.problem_id AND " + SearchedText.PROBLEM.holds("p", names)
                                + ")) OFFSET 0")
                + " OR " + aQuoteOf("result", SearchedText.EVIDENCE.holds("e", names) + " OFFSET 0") + ")";
    }

    /** Whether the capture of the review item {@code m} has a copied identity {@code copy} of the person. */
    private static String hasCopiedIdentity(String condition) {
        return "(m.workspace_id,m.review_id,m.practice_id,m.item_id) IN(SELECT copy.workspace_id,copy.review_id,"
                + "copy.practice_id,copy.item_id FROM jsonb_array_elements(CAST(:copies AS jsonb)) person"
                + " JOIN review_item_copied_identity copy ON " + CopiedIdentityMatch.PERSON + condition + ")";
    }

    /** Whether the capture of the review item {@code m} copied the person's words or changes, or only named them. */
    private static final String NAMED_THE_PERSON = hasCopiedIdentity("");

    /**
     * Whether the review item {@code m} copied the person's words: its own copied identities decide. A record of an
     * earlier release also names the people of each earlier result that its capture copied. The job's receipt gains more
     * people afterwards, when the feedback's composition reads the developer's earlier results, so it would name people
     * whom this result never read. A record that is not complete names everyone whose words the item may hold. An item
     * can also have no record: see {@link #heldWithoutRecord}.
     */
    private static final String COPIED_THE_PERSON = hasCopiedIdentity(" WHERE NOT copy.only_named");

    /** Whether the review item {@code m} has a complete record of the people whose words its capture copied. */
    private static final String RECORDED = "COALESCE(m.detail->'custody'->>'complete','false')='true'";

    /**
     * Whether the text of {@code row}, a result or feedback without a complete record, names the person. The evidence of
     * a run names only who wrote a text, and no record names a person whom a quote mentions, so the text itself decides.
     * On work where the person had a part, each of their names counts. On other work of a workspace where they were
     * active, a single word can be somebody else's or an ordinary word, so only {@code :mentions} count.
     */
    private static String heldWithoutRecord(String row, UnaryOperator<String> holds) {
        return "(" + row + ".item_id=ANY(:personItems) AND " + holds.apply(":names") + " OR "
                + activeWorkspace(row + ".workspace_id") + " AND " + holds.apply(":mentions") + ")";
    }

    private static String resultsOfItems(String condition) {
        return "id IN(SELECT r.id FROM review_item m JOIN result r ON r.workspace_id=m.workspace_id AND r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id WHERE "
                + condition + ")";
    }

    /**
     * The board reviews that the person asked for (ADR 0165). Their results name no person. They rest on the
     * copy that the person sent, so they are the requester's.
     */
    private static final String OF_BOARD_REVIEW = "review_id=ANY(:boardReviews)";

    // Migrated review IDs preserve producer job IDs after runtime retention removes the job pointer.
    // A result whose capture only named the person goes when it repeats their name. Its text is read last, so only for
    // these results. The text of a result of the current model without a complete record is read too.
    private static final String RESULT_IDS =
            "SELECT id FROM result WHERE about_account_id=:account OR id=ANY(:derivedResults) OR " + OF_BOARD_REVIEW
                    + " OR (evidence_version="
                    + EvidenceVersion.MIGRATED
                    + " AND review_id=ANY(:derivedJobs)) OR " + resultsOfItems(COPIED_THE_PERSON) + " OR ("
                    + resultsOfItems(NAMED_THE_PERSON) + " AND " + resultHolds(":names") + ") OR (evidence_version<>"
                    + EvidenceVersion.MIGRATED + " AND NOT " + resultsOfItems(RECORDED) + " AND "
                    + heldWithoutRecord("result", PracticesPersonDataCatalog::resultHolds) + ")";

    /** As {@link #resultHolds}, for one feedback, its notes and the answers that show it. */
    private static String feedbackHolds(String workspace, String id, String names) {
        return "(EXISTS(SELECT 1 FROM feedback held WHERE held.workspace_id=" + workspace + " AND held.id=" + id
                + " AND " + SearchedText.FEEDBACK.holds("held", names)
                + " OFFSET 0) OR EXISTS(SELECT 1 FROM feedback_copy c LEFT JOIN conversation_entry e"
                + " ON e.workspace_id=c.workspace_id AND (e.id=c.conversation_entry_id"
                + " OR (e.turn_id=c.conversation_turn_id AND e.kind='ANSWER'))"
                + " WHERE c.workspace_id=" + workspace + " AND c.feedback_id=" + id + " AND ("
                + SearchedText.FEEDBACK_COPY.holds("c", names) + " OR "
                + SearchedText.CONVERSATION_ENTRY.holds("e", names) + ") OFFSET 0))";
    }

    /**
     * The feedback whose composition read the person's words: its own record decides. A record that is not complete
     * names everyone whose words the piece may contain. Feedback whose record only names the person goes when it repeats
     * their name. Its words are also in its copies: a note keeps them there alone, and a copy in a conversation keeps
     * them in the answer, which it names only by its turn while the receipt is not confirmed. OFFSET 0 keeps PostgreSQL
     * from reading the text of every feedback once instead. Feedback without a complete record goes by its text too,
     * because the people of its record need not include one whom a quote mentions.
     */
    private static final String FEEDBACK_IDS_OF_COPIES = "SELECT copy.feedback_id FROM"
            + " jsonb_array_elements(CAST(:copies AS jsonb)) person JOIN feedback_copied_identity copy ON "
            + CopiedIdentityMatch.PERSON + " WHERE NOT copy.only_named OR "
            + feedbackHolds("copy.workspace_id", "copy.feedback_id", ":names")
            + " UNION SELECT f.id FROM feedback f WHERE NOT f.copied_identities_recorded AND "
            + heldWithoutRecord("f", names -> feedbackHolds("f.workspace_id", "f.id", names));

    /** Replaces an erased administrator's words where a constraint needs text; guard_feedback_history admits it. */
    private static final String REDACTED = "'Erased administrator text'";

    /**
     * Whether the workspace in {@code column} is one where the person was active. {@link PersonBindings} binds the
     * workspaces of their memberships, also those they left, and of the items of their sources. The rest comes from
     * this module's tables: a result or feedback with them as its developer, a review item or migrated result of a job
     * derived from their evidence, and a copy record that names them. The copy record of a result of migrated
     * history can be missing or incomplete, so an erasure clears it in each of these workspaces.
     */
    private static String activeWorkspace(String column) {
        return "(" + column + "=ANY(:activeWorkspaces) OR " + column + " IN("
                + "SELECT workspace_id FROM result WHERE about_account_id=:account"
                + " UNION SELECT workspace_id FROM feedback WHERE person_account_id=:account"
                + " UNION SELECT workspace_id FROM review_item WHERE job_id=ANY(:derivedJobs)"
                + " UNION SELECT workspace_id FROM result WHERE review_id=ANY(:derivedJobs)"
                + " UNION SELECT copy.workspace_id FROM jsonb_array_elements(CAST(:copies AS jsonb)) person"
                + " JOIN review_item_copied_identity copy ON " + CopiedIdentityMatch.PERSON
                + " UNION SELECT copy.workspace_id FROM jsonb_array_elements(CAST(:copies AS jsonb)) person"
                + " JOIN feedback_copied_identity copy ON " + CopiedIdentityMatch.PERSON + "))";
    }

    /**
     * Feedback of migrated history in a workspace where the person was active. The 1.0 upgrade marked
     * the review with {@code MIGRATION}, or the feedback rests on a migrated result and has no
     * complete record of the people whose words it copied. A result can lose its evidence on
     * upgrade while the feedback keeps its own record.
     */
    private static final String MIGRATED_FEEDBACK_IDS = "SELECT f.id FROM feedback f WHERE "
            + activeWorkspace("f.workspace_id")
            + " AND (EXISTS(SELECT 1 FROM review v WHERE v.workspace_id=f.workspace_id AND v.id=f.review_id AND"
            + " jsonb_exists(v.checks,'MIGRATION')) OR EXISTS(SELECT 1 FROM text_source b JOIN result r ON"
            + " r.id=b.result_id AND r.workspace_id=b.workspace_id WHERE b.workspace_id=f.workspace_id AND"
            + " b.feedback_id=f.id AND NOT f.copied_identities_recorded AND r.evidence_version="
            + EvidenceVersion.MIGRATED + "))";

    /** Replaces the text of a migrated result and its marks; guard_result_facts admits it on a migrated result. */
    static final String ERASED_TEXT = EvidenceVersion.CLEARED_SUMMARY;

    private static final String ERASED = "'" + ERASED_TEXT + "'";

    /**
     * The source kinds of a migrated result stay, in {@code source_kinds} and in the row of each quote. Erasure keeps
     * the item identity, including its kind, as Work keeps the item itself.
     */
    private static final String MIGRATED_RESULT_TEXT = "summary=CASE WHEN summary IS NULL THEN NULL ELSE " + ERASED
            + " END,explanation=NULL,example_note=NULL,facts=NULL,warrants=NULL";

    /** What a result {@code t} says about each problem, and its quotes, without the persons who wrote a quote. */
    private static final String PROOF_OF_RESULT = """
            jsonb_build_object('id', t.id,
                'sightings', COALESCE((SELECT jsonb_agg(to_jsonb(s) - 'result_id' - 'workspace_id' ORDER BY s.position,
                        s.problem_id)
                    FROM sighting s WHERE s.workspace_id=t.workspace_id AND s.result_id=t.id), '[]'),
                'evidence', COALESCE((SELECT jsonb_agg(to_jsonb(e) - 'result_id' - 'workspace_id' - 'writer_keys'
                        - 'writer_account_ids' ORDER BY e.ordinal)
                    FROM evidence e WHERE e.workspace_id=t.workspace_id AND e.result_id=t.id), '[]'))::text
            """;

    /** The columns of a quote that can hold a person's words: the quote, and the names of the place it is from. */
    private static final List<String> QUOTE_TEXT =
            List.of("quote", "source_path", "path", "part_native_id", "part_scope", "part_label");

    private static final String MIGRATED_MARK_TEXT =
            "reason=" + ERASED + ",removal_reason=CASE WHEN removal_reason IS NULL THEN NULL ELSE " + ERASED + " END";

    /** A migrated result {@code t} that still holds text, in itself, a sighting, a quote or a mark. */
    private static final String HOLDS_TEXT = "(t.summary<>" + ERASED
            + " OR t.explanation IS NOT NULL OR t.example_note IS NOT NULL OR t.facts IS NOT NULL"
            + " OR t.warrants IS NOT NULL"
            + " OR "
            + aSightingOf(
                    "t",
                    "(s.statement IS NOT NULL OR s.explanation IS NOT NULL OR s.basis IS NOT NULL"
                            + " OR s.next_step IS NOT NULL)")
            + " OR " + aQuoteOf("t", "num_nonnulls(e." + String.join(",e.", QUOTE_TEXT) + ")>0")
            + " OR EXISTS(SELECT 1 FROM result_mark k WHERE k.workspace_id=t.workspace_id AND k.result_id=t.id AND"
            + " (k.reason<>" + ERASED + " OR k.removal_reason<>" + ERASED + ")))";

    private static final String FEEDBACK_IDS =
            "SELECT id FROM feedback WHERE person_account_id=:account OR id IN(SELECT feedback_id FROM text_source WHERE"
                    + " result_id IN(" + RESULT_IDS + ")) OR id IN(" + FEEDBACK_IDS_OF_COPIES + ") OR id IN("
                    + MIGRATED_FEEDBACK_IDS + ")";

    /** The person's feedback with every revision of its quiet-edit lineages, which an erasure takes together. */
    private static final String LINEAGE_IDS = FeedbackPersonDataStore.lineagesOf(FEEDBACK_IDS);

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final FeedbackCopyCleanupCustody custody;
    private final PersonFeedbackAnswerRedaction answers;
    private final FeedbackCopyLocations locations;
    private final PersonBindings bindings;
    private final FeedbackResultErasure lateFeedback;
    private final MigratedProofText migratedProof;
    private final RunningActions actions;
    private final ObjectProvider<SlackReplyDeletion> slackReplyDeletion;
    private final ConversationContextLocks context;
    private final OwnerScope owners;

    @Override
    public Found of(long accountId) {
        var parameters = Map.of("account", accountId);
        var reviews = jdbc.query(
                "SELECT DISTINCT review_id FROM feedback WHERE person_account_id=:account",
                parameters,
                (row, n) -> Objects.requireNonNull(row.getObject(1, UUID.class)));
        var turns = jdbc.query(
                """
            SELECT t.id,t.workspace_id FROM conversation_turn t JOIN conversation c
              ON (c.id,c.workspace_id)=(t.conversation_id,t.workspace_id)
            WHERE c.account_id=:account
            """,
                parameters,
                (row, n) -> new Turn(Objects.requireNonNull(row.getObject(1, UUID.class)), row.getLong(2)));
        return new Found(Set.copyOf(reviews), Set.copyOf(turns));
    }

    @Override
    public void eraseAccount(long accountId) {
        jdbc.update("DELETE FROM work_copy_generation WHERE account_id = :account", Map.of("account", accountId));
        owners.ofJob(accountId);
        var _ = ReviewFeedbackPersonDataStore.erase(jdbc);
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
        var places = new FeedbackCopyLocationPersonDataStore(jdbc, mapper, bindings);
        var copies = new ExternalFeedbackPersonDataStore(
                custody,
                answers,
                locations,
                context,
                places,
                jdbc,
                mapper,
                bindings,
                "feedback_copy",
                "feedback_copy",
                "t.feedback_id",
                FEEDBACK_IDS,
                "id,workspace_id,feedback_id,kind,position,body,path,start_line,end_line,side,removal_asked_at,conversation_turn_id,conversation_entry_id,created_at");
        return List.<PersonDataContributor>of(
                        new LiveJdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "work_copy_generation",
                                "work_copy_generation",
                                "t.account_id=:account",
                                "workspace_id,copy_lane,last_generation",
                                "workspace_id,copy_lane",
                                ""),
                        new ReviewFeedbackPersonDataStore(jdbc, mapper),
                        trials(),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review",
                                "review",
                                // A session writes its question about the work of these people.
                                "t.requested_by_id=:account OR (t.cause_source='SESSION' AND t.question IS NOT NULL"
                                        + " AND EXISTS(SELECT 1 FROM review_person rp WHERE rp.workspace_id=t.workspace_id"
                                        + " AND rp.review_id=t.id AND rp.account_id=:account))",
                                "id,workspace_id,kind,origin,requested_by_id,question,created_at,ordered_at,completed_at",
                                "id,workspace_id",
                                "requested_by_id=NULL,saved_case_id=NULL,question=NULL,question_sources=NULL"),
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
                                        + " confirmed_by_account_id=:account THEN NULL ELSE confirmed_by_account_id END"),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "review_schedule",
                                "review_schedule",
                                "t.created_by_account_id=:account",
                                "id,workspace_id,kind,cadence,enabled,created_by_account_id,created_at,last_run_at,next_run_at",
                                "id,workspace_id",
                                "created_by_account_id=NULL"),
                        new FeedbackPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "feedback_response",
                                "feedback_response",
                                "t.feedback_id",
                                FEEDBACK_IDS,
                                "id,workspace_id,feedback_id,resolution,usefulness,comment,admins_may_read,created_at"),
                        new CardCommandPersonDataStore(jdbc, mapper, bindings, LINEAGE_IDS),
                        // A thread resolution goes with the developer's copy.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "feedback_thread_resolution",
                                "feedback_thread_resolution",
                                "t.copy_id IN(SELECT id FROM feedback_copy WHERE feedback_id IN " + LINEAGE_IDS + ")",
                                THREAD_RESOLUTION_COLUMNS,
                                "id,workspace_id",
                                "") {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                byWorkspace(selection).forEach(custody::eraseThreadMessages);
                                return super.erase(selection, frozenScope);
                            }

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
                                                        + " c.id=t.copy_id AND c.workspace_id=t.workspace_id AND f.person_account_id="
                                                        + account
                                                        + ") THEN "
                                                        + full
                                                        + " ELSE jsonb_build_object('id',t.id,'workspace_id',"
                                                        + "t.workspace_id) END)::text",
                                                """
                                                (SELECT r.*, coalesce(m.wanted,false) AS resolved,
                                                  CASE WHEN r.stop_reason IS NOT NULL THEN 'STOPPED'
                                                    WHEN m.wanted IS DISTINCT FROM m.seen THEN 'PENDING' ELSE 'DONE' END AS state,
                                                  m.generation,m.actor,m.provider,m.resolve_written
                                                 FROM feedback_thread_resolution r
                                                 JOIN LATERAL public.thread_receipt(r.workspace_id,r.id) m ON true) t
                                                """,
                                                selection)
                                        .stream()
                                        .sorted(Comparator.comparing(
                                                row -> row.path("id").asString()))
                                        .toList();
                            }
                        },
                        new SlackReplyDeletionPersonDataStore(copies, places, actions, slackReplyDeletion),
                        copies,
                        places,
                        new FeedbackPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "feedback_basis",
                                "text_source",
                                "t.feedback_id",
                                FEEDBACK_IDS,
                                "id,workspace_id,feedback_id,person_account_id,result_id,problem_id,ordinal"),
                        // After the feedback: a withdrawal hides its feedback's text, also from a new account export,
                        // so it
                        // never goes in a commit before its feedback. The feedback step deletes these rows (ON DELETE
                        // CASCADE); this step exports them and counts them.
                        new FeedbackPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "feedback_decision",
                                "feedback_decision",
                                "t.feedback_id",
                                FEEDBACK_IDS,
                                "id,workspace_id,feedback_id,action,actor_account_id,reason,note,content_digest,decided_at") {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                super.erase(selection, frozenScope);
                                return selection.rows().size();
                            }
                        },
                        new FeedbackPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "feedback",
                                "feedback",
                                "t.id",
                                FEEDBACK_IDS,
                                "id,workspace_id,review_id,item_id,item_kind,item_tool,person_account_id,destination,state,stop_reason,body,replaces_id,created_at,delivered_at,checks,composition") {
                            // The lineages are read again under their locks, so a quiet edit that came after the
                            // admission goes with the revisions that it edits. The selection also names feedback of
                            // other developers, whose sends stay. Their copies are already gone, so the writes that
                            // still hold a lane are found by the feedback itself, also feedback that is gone already.
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                long erased = 0;
                                for (var group : byWorkspace(selection).entrySet()) {
                                    erased += lateFeedback.delete(group.getKey(), Set.of(), group.getValue());
                                    lateFeedback.releaseWrites(group.getKey(), group.getValue());
                                }
                                return erased;
                            }
                        },
                        // Deleting the feedback deletes its rows (ON DELETE CASCADE). This step exports them, and it
                        // deletes those of the feedback that stays.
                        new CopiedIdentityPersonDataStore(
                                jdbc, mapper, bindings, "feedback_copied_identity", "feedback_id"),
                        // Last, after every store whose rows a copy authorizes: the copies that remain stay with
                        // their review items until then. A review item that an earlier store deletes takes its copies
                        // with it through the cascade, as its detail list did before the copies had their own table.
                        new CopiedIdentityPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "review_item_copied_identity",
                                "review_id,practice_id,item_id,made_change"),
                        new ReviewItemPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "review_item",
                                "review_item",
                                "t." + OF_BOARD_REVIEW + " OR EXISTS(SELECT 1 FROM result r"
                                        + " WHERE (r.workspace_id,r.review_id,r.practice_id,r.item_id)="
                                        + "(t.workspace_id,t.review_id,t.practice_id,t.item_id)"
                                        + " GROUP BY r.review_id HAVING bool_and(r.id IN(" + RESULT_IDS + ")))"
                                        + " OR EXISTS(SELECT 1 FROM review_item m WHERE"
                                        + " (m.workspace_id,m.review_id,m.practice_id,m.item_id)="
                                        + "(t.workspace_id,t.review_id,t.practice_id,t.item_id) AND "
                                        + NAMED_THE_PERSON + " AND NOT EXISTS(SELECT FROM result r WHERE"
                                        + " (r.workspace_id,r.review_id,r.practice_id,r.item_id)="
                                        + "(m.workspace_id,m.review_id,m.practice_id,m.item_id)))",
                                "workspace_id,review_id,practice_id,item_id,item_kind,item_version,state,job_id,attempted_at,reason,detail",
                                "workspace_id,review_id,practice_id,item_id",
                                ""),
                        // Deleting a result deletes its quotes and its sightings (ON DELETE CASCADE) in the same
                        // commit.
                        // This step runs after the review items, which name whose words a result copied. A history read
                        // refuses each result that an active erasure froze here until the erasure completes, so a stop
                        // between the two steps opens nothing (Removals.Held.RESULT, #5223).
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "result",
                                "result",
                                "t.id IN(" + RESULT_IDS + ")",
                                "id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,explanation,warrants,example_note,facts,evidence_version,recorded_at,replaced_at,ended_at,end_reason",
                                "id,workspace_id",
                                "") {
                            // The problems and the quotes of a result belong to its record. They go with its row.
                            @Override
                            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                                Map<String, JsonNode> proofs =
                                        querySelected(PROOF_OF_RESULT, "result t", selection).stream()
                                                .collect(Collectors.toMap(
                                                        proof ->
                                                                proof.path("id").asString(),
                                                        proof -> proof));
                                var rows = super.export(selection, frozenScope);
                                for (var row : rows) {
                                    var proof = proofs.get(row.path("id").asString());
                                    if (proof != null && row instanceof ObjectNode result)
                                        result.set("sightings", proof.path("sightings"))
                                                .set("evidence", proof.path("evidence"));
                                }
                                return rows;
                            }

                            // In this step's transaction, before the delete: feedback written from these results, also
                            // after the request was admitted, goes with them (#5350). Feedback that copied the person
                            // goes too when its results stay. The step's count includes that feedback, because no
                            // feedback step selected it. The context fence of every workspace comes first, before the
                            // first workspace's results.
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                Map<Long, Set<UUID>> deleted = byWorkspace(selection);
                                // This read only names the workspaces to fence. The feedback is read after the
                                // results are locked, so feedback that commits during the fence wait is seen.
                                Set<Long> fenced = new TreeSet<>(deleted.keySet());
                                fenced.addAll(jdbc.queryForList(
                                        "SELECT DISTINCT f.workspace_id FROM feedback f WHERE f.id IN("
                                                + FEEDBACK_IDS_OF_COPIES + ")",
                                        bindings(frozenScope),
                                        Long.class));
                                context.exclude(fenced);
                                deleted.forEach(lateFeedback::lockResults);
                                Map<Long, Set<UUID>> copying = new TreeMap<>();
                                fenced.forEach(workspace -> ids(copying, workspace));
                                jdbc.query(
                                        "SELECT f.workspace_id,f.id FROM feedback f WHERE f.id IN("
                                                + FEEDBACK_IDS_OF_COPIES + ")",
                                        bindings(frozenScope),
                                        row -> {
                                            ids(copying, row.getLong(1))
                                                    .add(Objects.requireNonNull(row.getObject(2, UUID.class)));
                                        });
                                // Feedback in a workspace that only this read names committed during the wait. Its
                                // fence comes after the result locks. Only one person erasure pass at a time holds
                                // the copy fence, and only these passes hold the fences of several workspaces. Any
                                // other holder of this fence locks rows of its own workspace only, and no result
                                // locked above is in it, so this wait closes no cycle of waits.
                                context.exclude(copying.keySet());
                                long late = 0;
                                for (var group : copying.entrySet())
                                    late += lateFeedback.delete(
                                            group.getKey(),
                                            deleted.getOrDefault(group.getKey(), Set.of()),
                                            group.getValue());
                                deleted.forEach(lateFeedback::keepReplaced);
                                return late + super.erase(selection, frozenScope);
                            }
                        },
                        // A problem belongs to its item and to no result, so the result step leaves it. This step
                        // selects each problem about the person, and each one whose sightings, seen or not, are all of
                        // results that the result step deletes. It deletes a problem when no result says something
                        // about it any more, so a problem that got a sighting since the selection stays.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "problem",
                                "problem",
                                "t.about_account_id=:account OR EXISTS(SELECT 1 FROM sighting x WHERE"
                                        + " x.workspace_id=t.workspace_id AND x.problem_id=t.id GROUP BY x.problem_id"
                                        + " HAVING bool_and(x.result_id IN(" + RESULT_IDS + ")))",
                                "id,workspace_id,item_id,practice_id,about_account_id,about_role,key",
                                "id,workspace_id",
                                "") {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                return eraseSelectedWhere(
                                        selection,
                                        frozenScope,
                                        "NOT EXISTS(SELECT 1 FROM sighting x WHERE x.workspace_id=t.workspace_id"
                                                + " AND x.problem_id=t.id)");
                            }
                        },
                        // Deleting a result deletes its marks (ON DELETE CASCADE) in the same commit. A mark step that
                        // ran before the result step would commit on its own, and the result would stand without its
                        // mark until the result step commits.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "result_mark",
                                "result_mark",
                                "t.result_id IN(" + RESULT_IDS + ")",
                                "id,workspace_id,result_id,kind,reason,created_by_id,created_at,removed_by_id,removed_at,removal_reason",
                                "id,workspace_id",
                                "") {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                super.erase(selection, frozenScope);
                                return selection.rows().size();
                            }
                        },
                        // The copy record of a result of migrated history can be missing or incomplete, so it cannot
                        // tell whose words the result holds. In each workspace where the person was active, its text
                        // goes and its facts stay:
                        // practice and version, item with its kind and revision, who it is about, outcome, the
                        // severity of each problem, and the date.
                        // The text of its sightings, quotes and marks goes in the same transaction. The rows that the
                        // result step deletes are not selected. A person export lists these results by their keys
                        // alone.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "migrated_result_text",
                                "result",
                                "t.evidence_version=" + EvidenceVersion.MIGRATED + " AND "
                                        + activeWorkspace("t.workspace_id") + " AND t.id NOT IN(" + RESULT_IDS
                                        + ") AND "
                                        + HOLDS_TEXT,
                                "id,workspace_id",
                                "id,workspace_id",
                                MIGRATED_RESULT_TEXT) {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                if (selection.rows().isEmpty()) return 0;
                                // First the results, in id order: a mark's writer also locks the result first.
                                var selected = byWorkspace(selection);
                                selected.forEach(lateFeedback::lockResults);
                                selected.forEach(migratedProof::clear);
                                var keys = Map.of(
                                        "keys",
                                        mapper.writeValueAsString(selection.rows().stream()
                                                .map(PersonDataSelection.RowKey::columns)
                                                .toList()));
                                String ofSelected = " FROM jsonb_to_recordset(CAST(:keys AS jsonb))"
                                        + " s(id uuid,workspace_id bigint) WHERE t.workspace_id=s.workspace_id"
                                        + " AND t.result_id=s.id";
                                jdbc.update("UPDATE result_mark t SET " + MIGRATED_MARK_TEXT + ofSelected, keys);
                                return super.erase(selection, frozenScope);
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
                                "created_by_id=NULL,reason=" + REDACTED),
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
                                        + REDACTED + " END"),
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
                                        + REDACTED + " END"))
                .stream()
                .map(store -> (PersonDataContributor) new CapturedPersonDataContributor(store, bindings, jdbc, mapper))
                .toList();
    }

    private JdbcPersonDataStore trials() {
        // A trial that read the person's work, or evidence derived from their copies, loses its
        // report: the report cites that work (ADR 0118), so a person whom a copy only names counts too. Without a
        // complete record, the work itself tells whether the person had a part in it.
        // Its memberships go with the review_item store.
        // The report holds every developer's outcome, so a person export names the trial without it.
        return new JdbcPersonDataStore(
                jdbc,
                mapper,
                "trial",
                "review",
                "t.origin='TRIAL' AND t.report IS NOT NULL AND EXISTS(SELECT 1 FROM review_item m WHERE"
                        + " m.workspace_id=t.workspace_id AND m.review_id=t.id"
                        + " AND (EXISTS(SELECT 1 FROM review_person rp WHERE rp.workspace_id=m.workspace_id AND rp.review_id=m.review_id AND rp.account_id=:account) OR "
                        + NAMED_THE_PERSON + " OR (NOT " + RECORDED + " AND m.item_id=ANY(:personItems))"
                        + " OR EXISTS(SELECT 1 FROM jsonb_array_elements_text("
                        + "m.detail->'custody'->'repositoryIds') repo WHERE repo.value::bigint=ANY(:repositories))))",
                "id,workspace_id,status,created_at,completed_at",
                "id,workspace_id",
                "report=NULL") {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(bindings.forTrials(person, PracticesPersonDataCatalog.this.mapper));
            }
        };
    }

    private static Map<Long, Set<UUID>> byWorkspace(PersonDataSelection selection) {
        Map<Long, Set<UUID>> ids = new TreeMap<>();
        for (var row : selection.rows())
            ids(ids, Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id"))))
                    .add(UUID.fromString(Objects.requireNonNull(row.columns().get("id"))));
        return ids;
    }

    private static Set<UUID> ids(Map<Long, Set<UUID>> byWorkspace, long workspaceId) {
        return byWorkspace.computeIfAbsent(workspaceId, workspace -> new LinkedHashSet<>());
    }
}
