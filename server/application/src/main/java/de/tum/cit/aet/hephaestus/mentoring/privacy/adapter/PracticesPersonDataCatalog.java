package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.ErasedCheckLocks;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ErasedPlanWords;
import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.ProblemHistory;
import java.util.HashMap;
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
@Order(1) // The account step clears the review feedback before personal goals.
// The stores delete the person's checks through CHECK_IDS.
// The copied identities of a review item are deleted by CopiedIdentityPersonDataStore, and with their review item.
@ErasesColumns({
    "review_check.about_account_id",
    "problem.about_account_id",
    "review_item_copied_identity.subject",
    "review_feedback.account_id"
})
@PersonDataStores(
        value = {
            "feedback_response",
            "review_feedback",
            "slack_reply_deletion",
            "check_mark",
            "review_item_copied_identity",
            "review_item",
            "review_check",
            "problem",
            "check_mark_created_actor",
            "check_mark_removed_actor",
            "trial",
            "review",
            "review_batch",
            "review_schedule"
        },
        dependents = {
            @PersonDataStores.Dependent(table = "finding", store = "review_check"),
            @PersonDataStores.Dependent(table = "problem_absence", store = "review_check"),
            @PersonDataStores.Dependent(table = "evidence", store = "review_check")
        })
public class PracticesPersonDataCatalog implements PersonDataCatalog.ConversationStores, ConversationAccountErasure {
    /** Whether a finding {@code s} of the check {@code check} meets the condition, seen or not. */
    private static String aFindingOf(String check, String condition) {
        return "EXISTS(SELECT 1 FROM finding s WHERE s.workspace_id=" + check + ".workspace_id AND s.check_id=" + check
                + ".id AND " + condition + ")";
    }

    /** Whether a quote {@code e} of the check {@code check} meets the condition. */
    private static String aQuoteOf(String check, String condition) {
        return "EXISTS(SELECT 1 FROM evidence e WHERE e.workspace_id=" + check + ".workspace_id AND e.check_id=" + check
                + ".id AND " + condition + ")";
    }

    /**
     * Whether the check {@code check} repeats one of {@code names}: in its own text, in a finding, in the key of a
     * problem that it says something about, or in a quote. OFFSET 0 keeps PostgreSQL from reading the text of every
     * finding or quote once instead.
     */
    private static String checkHolds(String names) {
        return "(" + SearchedText.REVIEW_CHECK.holds("review_check", names) + " OR "
                + aFindingOf(
                        "review_check",
                        "(" + SearchedText.FINDING.holds("s", names)
                                + " OR EXISTS(SELECT 1 FROM problem p WHERE p.workspace_id=s.workspace_id"
                                + " AND p.id=s.problem_id AND " + SearchedText.PROBLEM.holds("p", names)
                                + ")) OFFSET 0")
                + " OR EXISTS(SELECT 1 FROM problem_absence a JOIN problem p ON p.workspace_id=a.workspace_id"
                + " AND p.id=a.problem_id WHERE a.workspace_id=review_check.workspace_id AND a.check_id=review_check.id AND "
                + SearchedText.PROBLEM.holds("p", names) + ")"
                + " OR " + aQuoteOf("review_check", SearchedText.EVIDENCE.holds("e", names) + " OFFSET 0") + ")";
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
     * earlier release also names the people of each earlier check that its capture copied. The job's receipt gains more
     * people afterwards, when the feedback's composition reads the developer's earlier checks, so it would name people
     * whom this check never read. A record that is not complete names everyone whose words the item may hold. An item
     * can also have no record: see {@link #heldWithoutRecord}.
     */
    private static final String COPIED_THE_PERSON = hasCopiedIdentity(" WHERE NOT copy.only_named");

    /** Whether the review item {@code m} has a complete record of the people whose words its capture copied. */
    private static final String RECORDED = "COALESCE(m.detail->'custody'->>'complete','false')='true'";

    /**
     * Whether the text of {@code row}, a check without a complete record, names the person. The evidence of
     * a run names only who wrote a text, and no record names a person whom a quote mentions, so the text itself decides.
     * On work where the person had a part, each of their names counts. On other work of a workspace where they were
     * active, a single word can be somebody else's or an ordinary word, so only {@code :mentions} count.
     */
    private static String heldWithoutRecord(String row, UnaryOperator<String> holds) {
        return "(" + row + ".item_id=ANY(:personItems) AND " + holds.apply(":names") + " OR "
                + activeWorkspace(row + ".workspace_id") + " AND " + holds.apply(":mentions") + ")";
    }

    private static String resultsOfItems(String condition) {
        return "id IN(SELECT r.id FROM review_item m JOIN review_check r ON r.workspace_id=m.workspace_id AND r.review_id=m.review_id AND r.practice_id=m.practice_id AND r.item_id=m.item_id WHERE "
                + condition + ")";
    }

    /**
     * The board reviews that the person asked for (ADR 0165). Their checks name no person. They rest on the
     * copy that the person sent, so they are the requester's.
     */
    private static final String OF_BOARD_REVIEW = "review_id=ANY(:boardReviews)";

    // A check whose capture only named the person goes when it repeats their name. Its text is read last, so only for
    // these checks. The text of a check of the current model without a complete record is read too.
    private static final String CHECK_IDS =
            "SELECT id FROM review_check WHERE about_account_id=:account OR id=ANY(:derivedChecks) OR "
                    + OF_BOARD_REVIEW
                    + " OR " + resultsOfItems(COPIED_THE_PERSON) + " OR ("
                    + resultsOfItems(NAMED_THE_PERSON) + " AND " + checkHolds(":names") + ") OR ("
                    + "NOT " + resultsOfItems(RECORDED) + " AND "
                    + heldWithoutRecord("review_check", PracticesPersonDataCatalog::checkHolds) + ")";

    /** Replaces an erased administrator's words where a constraint needs text. */
    private static final String REDACTED = "'Erased administrator text'";

    /**
     * Whether the workspace in {@code column} is one where the person was active. {@link PersonBindings} binds the
     * workspaces of their memberships, also those they left, and of the items of their sources. The rest comes from
     * this module's tables: a check with them as its developer, a review item of a job
     * derived from their evidence, and a copy record that names them.
     */
    private static String activeWorkspace(String column) {
        return "(" + column + "=ANY(:activeWorkspaces) OR " + column + " IN("
                + "SELECT workspace_id FROM review_check WHERE about_account_id=:account"
                + " UNION SELECT workspace_id FROM review_item WHERE job_id=ANY(:derivedJobs)"
                + " UNION SELECT copy.workspace_id FROM jsonb_array_elements(CAST(:copies AS jsonb)) person"
                + " JOIN review_item_copied_identity copy ON " + CopiedIdentityMatch.PERSON + "))";
    }

    /** What a check {@code t} says about each problem, and its quotes, without the persons who wrote a quote. */
    private static final String PROOF_OF_CHECK = """
            jsonb_build_object('id', t.id,
                'findings', COALESCE((SELECT jsonb_agg(to_jsonb(s) - 'check_id' - 'workspace_id' ORDER BY s.position,
                        s.problem_id)
                    FROM finding s WHERE s.workspace_id=t.workspace_id AND s.check_id=t.id), '[]'),
                'absentProblems', COALESCE((SELECT jsonb_agg(a.problem_id ORDER BY a.problem_id)
                    FROM problem_absence a WHERE a.workspace_id=t.workspace_id AND a.check_id=t.id), '[]'),
                'evidence', COALESCE((SELECT jsonb_agg(to_jsonb(e) - 'check_id' - 'workspace_id' - 'writer_keys'
                        - 'writer_account_ids' ORDER BY e.ordinal)
                    FROM evidence e WHERE e.workspace_id=t.workspace_id AND e.check_id=t.id), '[]'))::text
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonBindings bindings;
    private final ErasedCheckLocks checks;
    private final SlackDeliveries deliveries;
    private final ObjectProvider<SlackReplyDeletion> slackReplyDeletion;
    private final ConversationContextLocks context;
    private final OwnerScope owners;
    private final ActorPlaces actorPlaces;
    private final ErasedPlanWords planWords;

    @Override
    @WorkspaceAgnostic("Erasure clears the review feedback of this account in all its workspaces")
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        var _ = ReviewFeedbackPersonDataStore.erase(jdbc);
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.<PersonDataContributor>of(
                        new ReviewFeedbackPersonDataStore(jdbc, mapper),
                        trials(),
                        ActorStore.inWorkspaces(actorPlaces, reviews()),
                        ActorStore.inOrganizations(
                                actorPlaces,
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
                                                + " confirmed_by_account_id=:account THEN NULL ELSE confirmed_by_account_id END")),
                        ActorStore.inOrganizations(
                                actorPlaces,
                                new JdbcPersonDataStore(
                                        jdbc,
                                        mapper,
                                        "review_schedule",
                                        "review_schedule",
                                        "t.created_by_account_id=:account",
                                        "id,workspace_id,kind,cadence,enabled,created_by_account_id,created_at,last_run_at,moment_id",
                                        "id,workspace_id",
                                        "created_by_account_id=NULL")),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "feedback_response",
                                "feedback_response",
                                "t.account_id=:account",
                                "id,workspace_id,account_id,recurring_feedback_id,comment_key,finding_id,finding_version_id,resolution,usefulness,comment,admins_may_read,created_at",
                                "id,workspace_id",
                                ""),
                        new SlackReplyDeletionPersonDataStore(deliveries, slackReplyDeletion),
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
                                "t." + OF_BOARD_REVIEW + " OR EXISTS(SELECT 1 FROM review_check r"
                                        + " WHERE (r.workspace_id,r.review_id,r.practice_id,r.item_id)="
                                        + "(t.workspace_id,t.review_id,t.practice_id,t.item_id)"
                                        + " GROUP BY r.review_id HAVING bool_and(r.id IN(" + CHECK_IDS + ")))"
                                        + " OR EXISTS(SELECT 1 FROM review_item m WHERE"
                                        + " (m.workspace_id,m.review_id,m.practice_id,m.item_id)="
                                        + "(t.workspace_id,t.review_id,t.practice_id,t.item_id) AND "
                                        + NAMED_THE_PERSON + " AND NOT EXISTS(SELECT FROM review_check r WHERE"
                                        + " (r.workspace_id,r.review_id,r.practice_id,r.item_id)="
                                        + "(m.workspace_id,m.review_id,m.practice_id,m.item_id)))",
                                "workspace_id,review_id,practice_id,item_id,item_kind,item_version,state,job_id,attempted_at,reason,detail",
                                "workspace_id,review_id,practice_id,item_id",
                                ""),
                        // Deleting a check deletes its quotes and its findings (ON DELETE CASCADE) in the same
                        // commit.
                        // This step runs after the review items, which name whose words a check copied. A history read
                        // refuses each check that an active erasure froze here until the erasure completes, so a stop
                        // between the two steps opens nothing (Removals.Held.CHECK, #5223).
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "review_check",
                                "review_check",
                                "t.id IN(" + CHECK_IDS + ")",
                                "id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,explanation,warrants,example_note,facts,recorded_at,replaced_at",
                                "id,workspace_id",
                                "") {
                            // Each row also names the account that the check is about. The admission of an erasure
                            // expires the ready exports of these accounts: account_export_erasure_admitted() reads
                            // them from the frozen selection.
                            @Override
                            public PersonDataSelection select(PersonScope scope) {
                                var selected = super.select(scope);
                                if (selected.rows().isEmpty()) return selected;
                                var accounts = new HashMap<String, String>();
                                jdbc.query(
                                        "SELECT id,about_account_id FROM review_check WHERE id=ANY(:checks)"
                                                + " AND about_account_id IS NOT NULL",
                                        Map.of(
                                                "checks",
                                                byWorkspace(selected).values().stream()
                                                        .flatMap(Set::stream)
                                                        .toArray(UUID[]::new)),
                                        row -> {
                                            accounts.put(row.getString(1), row.getString(2));
                                        });
                                return new PersonDataSelection(selected.rows().stream()
                                        .map(row -> {
                                            var account =
                                                    accounts.get(row.columns().get("id"));
                                            if (account == null) return row;
                                            var columns = new HashMap<>(row.columns());
                                            columns.put("about_account_id", account);
                                            return new PersonDataSelection.RowKey(columns);
                                        })
                                        .toList());
                            }

                            // The problems and the quotes of a check belong to its record. They go with its row.
                            @Override
                            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                                Map<String, JsonNode> proofs =
                                        querySelected(PROOF_OF_CHECK, "review_check t", selection).stream()
                                                .collect(Collectors.toMap(
                                                        proof ->
                                                                proof.path("id").asString(),
                                                        proof -> proof));
                                var rows = super.export(selection, frozenScope);
                                for (var row : rows) {
                                    var proof = proofs.get(row.path("id").asString());
                                    if (proof != null && row instanceof ObjectNode check)
                                        check.set("findings", proof.path("findings"))
                                                .set("absentProblems", proof.path("absentProblems"))
                                                .set("evidence", proof.path("evidence"));
                                }
                                return rows;
                            }

                            // The context fence of every workspace comes first, before the first workspace's checks.
                            // The checks are then locked in the id order of every deletion of checks. The words that
                            // a session wrote from them go in the same transaction.
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                Map<Long, Set<UUID>> deleted = byWorkspace(selection);
                                context.exclude(new TreeSet<>(deleted.keySet()));
                                deleted.forEach(PracticesPersonDataCatalog.this.checks::lock);
                                // A check that commits later has words of its own, and it is not erased here.
                                deleted.forEach(this::forgetPlanWords);
                                deleted.forEach(PracticesPersonDataCatalog.this.checks::keepReplaced);
                                return super.erase(selection, frozenScope);
                            }

                            private void forgetPlanWords(long workspace, Set<UUID> checks) {
                                Set<Long> items = new TreeSet<>();
                                Set<UUID> problems = new TreeSet<>();
                                jdbc.query(
                                        "SELECT p.item_id,p.id FROM problem p WHERE p.workspace_id=:workspace AND p.id IN("
                                                + "SELECT s.problem_id FROM " + ProblemHistory.ROWS
                                                + " s WHERE s.workspace_id=:workspace"
                                                + " AND s.check_id=ANY(:checks))",
                                        Map.of("workspace", workspace, "checks", checks.toArray(UUID[]::new)),
                                        row -> {
                                            items.add(row.getLong(1));
                                            problems.add(Objects.requireNonNull(row.getObject(2, UUID.class)));
                                        });
                                if (!problems.isEmpty()) planWords.forgetFirst(workspace, items, problems);
                            }
                        },
                        // A problem belongs to its item and to no check, so the check step leaves it. This step
                        // selects each problem about the person, and each one whose findings, seen or not, are all of
                        // checks that the check step deletes. It deletes a problem when no check says something
                        // about it any more, so a problem that got a finding since the selection stays.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "problem",
                                "problem",
                                "t.about_account_id=:account OR EXISTS(SELECT 1 FROM " + ProblemHistory.ROWS
                                        + " x WHERE"
                                        + " x.workspace_id=t.workspace_id AND x.problem_id=t.id GROUP BY x.problem_id"
                                        + " HAVING bool_and(x.check_id IN(" + CHECK_IDS + ")))",
                                "id,workspace_id,item_id,practice_id,about_account_id,about_role,key",
                                "id,workspace_id",
                                "") {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                return eraseSelectedWhere(
                                        selection,
                                        frozenScope,
                                        "NOT EXISTS(SELECT 1 FROM " + ProblemHistory.ROWS
                                                + " x WHERE x.workspace_id=t.workspace_id" + " AND x.problem_id=t.id)");
                            }
                        },
                        // Deleting a check deletes its marks (ON DELETE CASCADE) in the same commit. A mark step that
                        // ran before the check step would commit on its own, and the check would stand without its
                        // mark until the check step commits.
                        new CopyingPersonDataStore(
                                jdbc,
                                mapper,
                                bindings,
                                "check_mark",
                                "check_mark",
                                "t.check_id IN(" + CHECK_IDS + ")",
                                "id,workspace_id,check_id,kind,reason,created_by_id,created_at,removed_by_id,removed_at,removal_reason",
                                "id,workspace_id",
                                "") {
                            @Override
                            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                                super.erase(selection, frozenScope);
                                return selection.rows().size();
                            }
                        },
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "check_mark_created_actor",
                                "check_mark",
                                "t.created_by_id=:account",
                                "id,workspace_id,check_id,created_by_id,created_at,reason",
                                "id,workspace_id",
                                "created_by_id=NULL,reason=" + REDACTED),
                        new JdbcPersonDataStore(
                                jdbc,
                                mapper,
                                "check_mark_removed_actor",
                                "check_mark",
                                "t.removed_by_id=:account",
                                "id,workspace_id,check_id,removed_by_id,removed_at,removal_reason",
                                "id,workspace_id",
                                // ck_check_mark_removed keeps removed_at and removal_reason set together.
                                "removed_by_id=NULL,removal_reason=CASE WHEN removal_reason IS NULL THEN NULL ELSE "
                                        + REDACTED + " END"))
                .stream()
                // An actor store finds its rows by the account alone, so a captured copy adds none.
                .map(store -> store instanceof ActorStore
                        ? store
                        : new CapturedPersonDataContributor(store, bindings, jdbc, mapper))
                .toList();
    }

    private JdbcPersonDataStore reviews() {
        return new JdbcPersonDataStore(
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
                "requested_by_id=NULL,saved_case_id=NULL,question=NULL,question_sources=NULL") {
            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                var rows = exportMatchingScope(selection, frozenScope);
                var account = frozenScope.accountId();
                if (account == null || rows.isEmpty()) return rows;
                // The requester keeps the outcome. A report can quote work they can no longer open.
                var results = querySelected("""
                        jsonb_build_object('id', t.id, 'requester', t.requested_by_id,
                            'outcome', CASE WHEN t.origin='TRIAL' THEN t.report #>> '{candidates,0,outcome}' END)
                        """, "review t", selection);
                var outcomes = new HashMap<String, String>();
                for (var result : results) {
                    if (result.path("requester").asLong(-1) != account.longValue()) continue;
                    var outcome = result.path("outcome").asString("");
                    if (Set.of("MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE")
                            .contains(outcome)) outcomes.put(result.path("id").asString(), outcome);
                }
                for (var row : rows) {
                    var outcome = outcomes.get(row.path("id").asString());
                    if (outcome != null && row instanceof ObjectNode review) review.put("outcome", outcome);
                }
                return rows;
            }
        };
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
