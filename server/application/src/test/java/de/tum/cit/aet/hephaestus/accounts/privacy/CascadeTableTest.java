package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.CascadeCause;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CascadeDependent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The cascade table of ADR 0128 decision 3: what each {@link CascadeCause} does to each {@link CascadeDependent}. A cell
 * holds one cause, one dependent kind and one action.
 *
 * <ul>
 *   <li>The action holds for every dependent of the kind under the cause. Where a stronger action holds for some of
 *       them, the reason says so.
 *   <li>A cell that changes the dependent names the tests that prove the action, entered through the cause.
 *   <li>A {@link Action#KEEP} cell states why the dependent stays. A gap names the issue that owns it.
 * </ul>
 *
 * <p>A producer of a dependent kind adds its constant to {@link CascadeDependent} and one cell here for each cause. A new
 * cause adds its constant to {@link CascadeCause} and one cell here for each dependent kind. Each store of the
 * person-data map names the dependent kinds it holds, so a new store must decide.
 */
class CascadeTableTest extends BaseUnitTest {

    enum Action {
        /**
         * The dependent holds none of the source's words when the transaction of the cause commits: its words are
         * redacted, or its row goes.
         */
        ERASE,

        /** The dependent goes before the cause completes. */
        DELETE,

        /**
         * A pending effect whose lane reads its source after the cause commits sends nothing: the lane withdraws it, and
         * its end deletes it.
         */
        WITHDRAW,

        /** Nothing changes. The cell states why, or names the issue that owns the gap. */
        KEEP
    }

    /**
     * @param proofs the tests that fail when the cause does not take this action, as {@code Class#method} under
     *     {@code de.tum.cit.aet.hephaestus}; optional for {@link Action#KEEP}
     * @param reason why the dependent stays, for {@link Action#KEEP}; otherwise a stronger action for some dependents,
     *     or empty
     */
    record Cell(CascadeCause cause, CascadeDependent dependent, Action action, List<String> proofs, String reason) {
        @Override
        public String toString() {
            return cause + " x " + dependent + " -> " + action;
        }
    }

    private static final String PACKAGE = "de.tum.cit.aet.hephaestus.";

    private static final String DERIVED_RESULTS = "reviews.privacy.adapter.ProviderDerivedErasureIntegrationTest#";
    private static final String RESTORE = "accounts.privacy.ErasureRecoveryRestoreIntegrationTest#";

    private static final String EXPORTS = "mentoring.sessions.ExportsOfAWorkspaceIntegrationTest#";

    private static final String MENTOR_SLACK = "mentoring.sessions.PersonalMessagePlacesIntegrationTest#";
    private static final String SAME_PERSON_PROOF =
            MENTOR_SLACK + "shouldSendAnAnswerOnlyToTheSamePersonInTheirDirectMessage";

    private static final String PROVIDER = "A completed request to the model provider cannot be retracted. The"
            + " provider's terms bound its copy (personal-data map, configured LLM provider).";

    private static final String BACKUPS = "A backup keeps its copy until the backup expires. A restore reapplies the"
            + " person erasures that its recovery manifest names before it serves data (ADR 0128 decision 9).";

    private static final String WITHDRAWN = "It withdraws the ready exports of everyone with a Mentor in the workspace,"
            + " also while the runtime is away. An export that was being built then ends after the sessions are told.";

    private static final String POSTED = "Only a person's erasure deletes a message that Hephaestus posted in Slack."
            + " Otherwise the provider keeps its copy, and removal goes through the operator path (personal-data map,"
            + " delivery destination).";

    static final List<Cell> CELLS = List.of(
            // WAITING_SLACK_MESSAGE
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.WAITING_SLACK_MESSAGE,
                    Action.WITHDRAW,
                    List.of(MENTOR_SLACK
                            + "thePlaceStaysWithTheOriginalSenderAndChannelThroughRetriesEditsAndDeletion"),
                    "A deleted question cannot acquire a new delivery."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.WAITING_SLACK_MESSAGE,
                    Action.KEEP,
                    List.of(SAME_PERSON_PROOF),
                    "The send checks the connection again, so nothing goes out after a disconnect."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.WAITING_SLACK_MESSAGE,
                    Action.KEEP,
                    List.of(SAME_PERSON_PROOF),
                    "The send checks the account of the recipient again, so nothing goes out to an erased person."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.WAITING_SLACK_MESSAGE,
                    Action.KEEP,
                    List.of(),
                    "No narrowing path changes a pending post."),
            // POSTED_SLACK_MESSAGE
            new Cell(CascadeCause.REMOVAL, CascadeDependent.POSTED_SLACK_MESSAGE, Action.KEEP, List.of(), POSTED),
            new Cell(
                    CascadeCause.SOURCE_ERASURE, CascadeDependent.POSTED_SLACK_MESSAGE, Action.KEEP, List.of(), POSTED),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.POSTED_SLACK_MESSAGE,
                    Action.DELETE,
                    List.of("accounts.privacy.SlackAnswerErasureIntegrationTest"
                            + "#shouldDeleteAListedReplyBeforeTheErasureCompletes"),
                    "A person's erasure deletes the replies that it lists: those that showed feedback about the person"
                            + " (#5447). A reply that Hephaestus cannot delete is listed for the administrator, and the"
                            + " erasure completes only after the administrator resolves it. Hephaestus's other answers in"
                            + " the person's own DM stay in Slack (#5842)."),
            new Cell(CascadeCause.NARROWING, CascadeDependent.POSTED_SLACK_MESSAGE, Action.KEEP, List.of(), POSTED),
            // SESSION_STORE
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.SESSION_STORE,
                    Action.DELETE,
                    List.of(
                            "mentoring.sessions.PersonalSessionOperationsTest#shouldTakeOnlyADeletionFromAPersonWhoLeft",
                            "mentoring.sessions.PersonalMessagePlacesIntegrationTest"
                                    + "#shouldSendAnAnswerOnlyToTheSamePersonInTheirDirectMessage"),
                    "The session removes the message with each answer and note that rests on it"
                            + " (runtime/test/session-door.ts)."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.SESSION_STORE,
                    Action.DELETE,
                    List.of(
                            "mentoring.sessions.ToolDisconnectsTest#shouldStayOpenWhileAMentorHasNotConfirmed",
                            "mentoring.sessions.ToolDisconnectsTest"
                                    + "#shouldTellEachSessionTheTimeOfTheLooksAgainAfterARestore"),
                    "The erasure of a source that a tool shows stays open until each session confirms that it ended what"
                            + " it wrote after a look at that time. The notes of a shared session stay after its"
                            + " repository is removed, until the workspace is purged: a gap."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.SESSION_STORE,
                    Action.DELETE,
                    List.of(
                            "mentoring.privacy.sessions.ConversationHistoryTest"
                                    + "#shouldNameEachStoreBeforeItsRowIsGoneWhileTheRuntimeIsOffline",
                            "mentoring.sessions.SessionSubjectsTest#shouldStayOpenUntilTheSessionConfirmsOrIsErased"),
                    "The transaction that removes the rows stores the command to the runtime. The server repeats it"
                            + " until the runtime confirms."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.SESSION_STORE,
                    Action.KEEP,
                    List.of(),
                    "A narrowing changes no stored note. Each call for work or results checks access again."),
            // MODEL_PROVIDER_COPY
            new Cell(CascadeCause.REMOVAL, CascadeDependent.MODEL_PROVIDER_COPY, Action.KEEP, List.of(), PROVIDER),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.MODEL_PROVIDER_COPY,
                    Action.KEEP,
                    List.of(),
                    PROVIDER),
            new Cell(CascadeCause.ERASURE, CascadeDependent.MODEL_PROVIDER_COPY, Action.KEEP, List.of(), PROVIDER),
            new Cell(CascadeCause.NARROWING, CascadeDependent.MODEL_PROVIDER_COPY, Action.KEEP, List.of(), PROVIDER),
            // BACKUP
            new Cell(CascadeCause.REMOVAL, CascadeDependent.BACKUP, Action.KEEP, List.of(), BACKUPS),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.BACKUP,
                    Action.KEEP,
                    List.of(
                            RESTORE + "shouldTakeAMonitoredRepositoryOffTheListAgain",
                            RESTORE + "shouldRemoveAgainTheKeptWorkOfAnExcludedRepository"),
                    "A backup keeps its copy until the backup expires. A restore reapplies the disconnects, collection"
                            + " removals, Slack channel erasures and repository removals that its recovery manifest"
                            + " names before it serves data. A disconnect erases the SCM mirror again."),
            new Cell(CascadeCause.ERASURE, CascadeDependent.BACKUP, Action.KEEP, List.of(), BACKUPS),
            new Cell(CascadeCause.NARROWING, CascadeDependent.BACKUP, Action.KEEP, List.of(), BACKUPS),
            // EXPORT
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.EXPORT,
                    Action.DELETE,
                    List.of(
                            "mentoring.sessions.PersonalSessionOperationsTest"
                                    + "#shouldStoreTheFactOfADeletionBeforeTheWordsGoAndEndTheReadyExportAfter",
                            EXPORTS + "shouldEndTheDownloadsOfTheWorkspaceWhenAMessageWithoutAKnownSenderIsDeleted"),
                    "The ready exports of the person end. If nobody knows who wrote the message, the ready exports of"
                            + " everyone with a Mentor in the workspace end."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.EXPORT,
                    Action.DELETE,
                    List.of(
                            EXPORTS + "shouldEndTheDownloadsOfTheWorkspaceWhenSlackIsDisconnected",
                            "mentoring.sessions.ToolDisconnectsTest#shouldWithdrawTheReadyExportsWithoutTheRuntime"),
                    WITHDRAWN + " A removed repository ends an export only when a result goes with it: a gap."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.EXPORT,
                    Action.DELETE,
                    List.of("mentoring.sessions.ToolDisconnectsTest#shouldWithdrawTheReadyExportsWithoutTheRuntime"),
                    WITHDRAWN + " The erased person's own exports go with the account."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.EXPORT,
                    Action.KEEP,
                    List.of(),
                    "A narrowing changes no message."),
            // PRACTICE_CHECK
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.PRACTICE_CHECK,
                    Action.KEEP,
                    List.of(),
                    "A practice result is about a provider item's work, such as a Slack thread, not about a"
                            + " conversation entry. Removing an entry changes no result."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.PRACTICE_CHECK,
                    Action.KEEP,
                    List.of(
                            "context.integrations.slack.sync.events.SlackIngestServiceTest#"
                                    + "eraseChannel_revokesConsentErasesDerivedFeedbackAndDeletesStoredContentPromptly",
                            DERIVED_RESULTS + "shouldEraseOnlyTheRowsOfTheEndedWorkUnlessItsToolDeletedIt",
                            DERIVED_RESULTS + "shouldEraseOnlyTheRowsOfTheWorkThatTheEndedConnectionBrought"),
                    "A Slack channel erasure, a Slack disconnect, an Outline disconnect and an SCM mirror erasure"
                            + " delete the results about their work and the feedback based on them (DerivedCheckEraser)."
                            + " An Outline collection removal"
                            + " does this for the documents whose rows it deletes. A document that Outline deleted and"
                            + " a repository removal keep the results about the work, which follow the feedback"
                            + " retention (personal-data map, practice proof)."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.PRACTICE_CHECK,
                    Action.ERASE,
                    List.of("accounts.privacy.AccountErasureIntegrationTest"
                            + "#shouldEraseNotMetResultsAndTheirProblemsWithoutTouchingAnotherPersonsCheck"),
                    "The person's own results go with their problems and their feedback."
                            + " Another person's result loses the proof that names the person."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.PRACTICE_CHECK,
                    Action.KEEP,
                    List.of(),
                    "A narrowing keeps the source, so the results about its work stay: a stopped repository keeps"
                            + " its indexed work, and a paused channel consent or an AI-choice change removes no"
                            + " result."));

    /**
     * The rows of the person-data map's main table that hold copies of their own, such as a copy outside PostgreSQL,
     * keyed by the row's name, with the dependent kinds each holds.
     */
    static final Map<String, Set<CascadeDependent>> OUTSIDE_ROWS = Map.ofEntries(
            Map.entry("PostgreSQL Profile", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL Goals", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL own changes to a Program", EnumSet.noneOf(CascadeDependent.class)),
            // One column of the workspace row, which the inventory already decides for: no copy lives elsewhere.
            Map.entry("PostgreSQL workspace support resources", EnumSet.noneOf(CascadeDependent.class)),
            // A restore check records a provider target and times. It carries no words or account.
            Map.entry("PostgreSQL restore checks", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL erasure reply deletes", EnumSet.noneOf(CascadeDependent.class)),
            // A request passes the address on once, to the outbox row of its email, which has a row of its own here.
            Map.entry("PostgreSQL erasure requests", EnumSet.noneOf(CascadeDependent.class)),
            // A removal names the mentor's post by workspace, effect id and Slack locator: no words and no account.
            // A board's ordering lock: workspace and board IDs only.
            Map.entry("PostgreSQL retained occasion evidence", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Temporary review capture and context copies", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry(
                    "Server-local repository mirrors, checkout caches and temporary evidence copies",
                    EnumSet.noneOf(CascadeDependent.class)),
            Map.entry(
                    "Research datasets outside the instance database, held by the research team at `[location]`",
                    EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Configured LLM provider", EnumSet.of(CascadeDependent.MODEL_PROVIDER_COPY)),
            Map.entry(
                    "GitHub/GitLab/Slack/Figma delivery destination",
                    EnumSet.of(CascadeDependent.POSTED_SLACK_MESSAGE)),
            Map.entry("Application metrics", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Optional trace export and log collection", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("External avatar hosts and browser caches", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Container logs and support bundles", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL and filesystem backups", EnumSet.of(CascadeDependent.BACKUP)),
            Map.entry("S3 privacy journal objects", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Durable sessions", EnumSet.of(CascadeDependent.SESSION_STORE)));

    /**
     * The rows of the person-data map's main table whose copies are the stores that they name, keyed by the row's name.
     * Every row of the main table is here or in {@link #OUTSIDE_ROWS}, so a new row decides, also when it names a known
     * store.
     */
    static final Set<String> STORE_ROWS = Set.of(
            "Workflow conversations",
            "PostgreSQL MCP client grants",
            "PostgreSQL Programs",
            "PostgreSQL texts of outcomes, activities and resources",
            "PostgreSQL connected Figma files",
            "PostgreSQL Outline mirror",
            "PostgreSQL commits",
            "PostgreSQL GitLab work",
            "PostgreSQL GitHub work",
            "PostgreSQL GitHub Discussions and Projects",
            "PostgreSQL GitHub repository readers",
            "PostgreSQL members of a connection",
            "PostgreSQL GitLab project readers",
            "PostgreSQL Slack channel members",
            "PostgreSQL Slack workspace members",
            "PostgreSQL Slack mirror",
            "PostgreSQL Slack direct message permissions",
            "PostgreSQL personal message delivery",
            "PostgreSQL `llm_usage_event`",
            "PostgreSQL account passkeys",
            "PostgreSQL account, identity and authentication rows",
            "PostgreSQL boards sent for a review",
            "PostgreSQL commit links",
            "PostgreSQL emergency access",
            "PostgreSQL first administrators",
            "PostgreSQL contributor profiles",
            "PostgreSQL durable work",
            "PostgreSQL feedback plan of an item",
            "PostgreSQL host pairing requests",
            "PostgreSQL installed-client sessions",
            "PostgreSQL instance-administration records",
            "PostgreSQL notification subscriptions",
            "PostgreSQL operation history",
            "PostgreSQL outbox",
            "PostgreSQL practice proof",
            "PostgreSQL practice versions",
            "PostgreSQL product reviews",
            "PostgreSQL provider event inbox",
            "PostgreSQL recovery facts",
            "PostgreSQL review feedback",
            "PostgreSQL answers of reviews",
            "PostgreSQL review runs",
            "PostgreSQL and object storage for evidence",
            "PostgreSQL sign-in rate limits",
            "PostgreSQL publications of practice versions",
            "PostgreSQL saved cases",
            "PostgreSQL work-copy generations",
            "PostgreSQL workflow decisions");

    /**
     * The dependent kinds that each store of the person-data map holds. A store that holds none is in
     * {@link #NO_DEPENDENT}.
     */
    static final Map<String, Set<CascadeDependent>> DEPENDENT_STORES = Map.ofEntries(
            Map.entry("agent_action", EnumSet.of(CascadeDependent.WAITING_SLACK_MESSAGE)),
            Map.entry("account_export", EnumSet.of(CascadeDependent.EXPORT)),
            Map.entry("review_check", EnumSet.of(CascadeDependent.PRACTICE_CHECK)),
            Map.entry("feedback", EnumSet.of(CascadeDependent.PRACTICE_CHECK)),
            Map.entry("review_item", EnumSet.of(CascadeDependent.PRACTICE_CHECK)));

    /**
     * The stores of the person-data map that hold no words of a conversation entry. A provider's own record of a Slack
     * message ({@code slack.message}, {@code provider_event}) is a source, not a copy of an entry: the Slack erasures
     * and the retentions delete it.
     */
    static final Set<String> NO_DEPENDENT = Set.of(
            "account",
            "account_feature",
            "account_public_activity_hidden_by_default",
            "activity_automation",
            "artifact",
            "auth_event",
            "auth_rate_limit_bucket",
            "client_session",
            "client_sign_in_handoff",
            "git.commit_file",
            "config_audit_event",
            "config_audit_event_acting_account",
            "config_audit_event_membership_subject",
            "captured_version",
            "evaluation_case",
            "workflow_conversation",
            "connection_audit",
            "connection_member",
            "connection_pause",
            "consent_decision",
            "event_publication",
            "feedback_basis",
            "feedback_copy",
            "feedback_copy_location",
            "feedback_decision",
            "feedback_decision_actor",
            "feedback_response",
            "git.commit",
            "first_admin",
            "emergency_access",
            "git.actor",
            "git.actor_account",
            "git.repository_history",
            "github.answer_choice",
            "github.comment",
            "github.discussion",
            "github.discussion_comment",
            "github.issue",
            "github.issue_assignee",
            "github.issue_closer",
            "github.milestone",
            "github.organization_member",
            "github.project",
            "github.project_field_value",
            "github.project_status_update",
            "github.pull_request",
            "github.pull_request_assignee",
            "github.pull_request_closer",
            "github.pull_request_merger",
            "github.repository_access",
            "github.repository_collaborator",
            "github.requested_reviewer",
            "github.review",
            "github.review_comment",
            "github.review_thread",
            "github.reviewer_requester",
            "github.status_check_rollup_context",
            "github.team_member",
            "github.team_requester",
            "gitlab.approval",
            "gitlab.discussion",
            "gitlab.group_member",
            "gitlab.issue",
            "gitlab.issue_assignee",
            "gitlab.issue_closer",
            "gitlab.merge_request",
            "gitlab.merge_request_assignee",
            "gitlab.merge_request_closer",
            "gitlab.merge_request_merger",
            "gitlab.milestone",
            "gitlab.note",
            "gitlab.pipeline_job",
            "gitlab.pipeline_test_suite",
            "gitlab.project_access",
            "gitlab.project_member",
            "gitlab.reviewer",
            "gitlab.reviewer_requester",
            "host_pairing",
            "identity",
            "identity_restriction",
            "installation_account",
            "instance_llm_settings",
            "issued_jwt",
            "item_event",
            "item_event_on_behalf_of",
            "item_event_change",
            "item_event_evidence",
            "item_event_requester",
            "llm_usage_event",
            "mcp_client_grant",
            "membership",
            "plan_program_person",
            "feedback_plan",
            "send_intent",
            "agreed_moment",
            "resting_comment",
            "item_news",
            "person_quiet",
            "send_pass",
            "session_item_read",
            "session_look",
            "feedback_plan_ended_session",
            "session_person",
            "notification_subscription",
            "oauth_state_nonce",
            "figma_file_author",
            "figma.file_access",
            "figma.member_grant",
            "outline.document_user",
            "outline.group_membership",
            "outline.collection_membership",
            "outline_comment",
            "outline_comment_resolver",
            "outline_revision",
            "outline_document",
            "outline_document_collaborator",
            "outline_document_editor",
            "passkey_challenge",
            "passkey_credential",
            "passkey_recovery_code",
            "person_data_request",
            "slack_reply_deletion",
            "person_data_request_administration",
            "person_data_store_administration",
            "practice_version",
            "practice_version_publication",
            "workflow_decision",
            "learning_entry_version",
            "privacy_journal",
            "problem",
            "evidence_author",
            "evidence_person",
            "check_person",
            "dispute_created_actor",
            "dispute_decided_actor",
            "evaluator_output_actor",
            "provider_event",
            "provider_event_replay",
            "provider_event_closure",
            "check_mark",
            "check_mark_created_actor",
            "check_mark_removed_actor",
            "review",
            "review_batch",
            "review_feedback",
            "review_item_copied_identity",
            "review_occasion",
            "review_schedule",
            "review_person",
            "review_target",
            "slack_channel_consent_event",
            "slack_channel_member",
            "slack_team_member",
            "slack_message",
            "slack_monitored_channel",
            "slack_participant_consent",
            "personal_message_delivery",
            "personal_message_place",
            "slack_direct_message_grant",
            "slack_thread",
            "sync_job",
            "trial",
            "provider_user",
            "workspace",
            "workspace_onboarding_settings",
            "work_copy_generation");

    private static final Path MAP = Path.of("../../docs/admin/dsms/personal-data-map.mdx");
    private static final String MAIN_TABLE = "| Store / copy |";
    private static final String INVENTORY = "| Store | Person export implementation | Person erasure implementation |";
    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]+)`");

    static Stream<CascadeDependent> dependents() {
        return Arrays.stream(CascadeDependent.values());
    }

    static Stream<Cell> cells() {
        return CELLS.stream();
    }

    static Stream<String> proofs() {
        return CELLS.stream().flatMap(cell -> cell.proofs().stream()).distinct();
    }

    @ParameterizedTest
    @MethodSource("dependents")
    void shouldHaveOneCellForEachCauseWhenADependentKindIsRegistered(CascadeDependent dependent) {
        assertThat(CELLS.stream().filter(cell -> cell.dependent() == dependent).map(Cell::cause))
                .as("the causes with a cell for %s", dependent)
                .containsExactlyInAnyOrder(CascadeCause.values());
    }

    @ParameterizedTest
    @MethodSource("cells")
    void shouldNameItsProofOrItsReasonWhenACellIsRegistered(Cell cell) {
        if (cell.action() == Action.KEEP) {
            assertThat(cell.reason()).as("why %s keeps the dependent", cell).isNotBlank();
        } else {
            assertThat(cell.proofs()).as("the tests that prove %s", cell).isNotEmpty();
        }
    }

    @ParameterizedTest
    @MethodSource("proofs")
    void shouldFindAnEnabledTestWhenACellNamesAProof(String proof) throws ClassNotFoundException {
        String[] parts = proof.split("#", -1);
        assertThat(parts).as("Class#method: %s", proof).hasSize(2);
        Class<?> test = Class.forName(PACKAGE + parts[0]);
        for (Class<?> enclosing = test; enclosing != null; enclosing = enclosing.getEnclosingClass()) {
            assertThat(enclosing.isAnnotationPresent(Disabled.class))
                    .as("%s is disabled", enclosing)
                    .isFalse();
        }
        assertThat(Arrays.stream(test.getDeclaredMethods())
                        .filter(method -> method.getName().equals(parts[1]))
                        .filter(CascadeTableTest::isEnabledTest))
                .as("an enabled test %s", proof)
                .hasSize(1);
    }

    /** The stores come from the person-data map, which {@code PersonalDataMapArchTest} holds to the runtime registry. */
    @Test
    void shouldDecideForEveryStoreOfThePersonDataMapWhichDependentKindsItHolds() throws IOException {
        Set<String> stores = mapStores();
        assertThat(DEPENDENT_STORES.keySet())
                .as("a store is a dependent or holds none, not both")
                .doesNotContainAnyElementsOf(NO_DEPENDENT);
        assertThat(new TreeSet<>(Stream.concat(DEPENDENT_STORES.keySet().stream(), NO_DEPENDENT.stream())
                        .collect(Collectors.toSet())))
                .as("every store of the person-data map, and no other, says which dependent kinds it holds")
                .containsExactlyElementsOf(stores);
        Set<CascadeDependent> stored = DEPENDENT_STORES.values().stream()
                .flatMap(Set::stream)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(CascadeDependent.class)));
        assertThat(stored)
                .as("the kinds that live in a store are the kinds that a store holds")
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(CascadeDependent.values())
                        .filter(kind -> kind.home() == CascadeDependent.Home.STORE)
                        .toList());
    }

    /**
     * Each row of the map's main table decides by its name, whether or not it names a store. A provider's copy, or a
     * remote copy of a store, cannot pass under a store that another row already decided for.
     */
    @Test
    void shouldDecideForEveryRowOfThePersonDataMapWhichDependentKindsItHolds() throws IOException {
        Set<String> stores = mapStores();
        String map = Files.readString(MAP);
        String table = map.substring(map.indexOf(MAIN_TABLE));
        Map<String, String> rows = table.lines()
                .skip(2)
                .takeWhile(line -> line.startsWith("|"))
                .map(line -> line.split("\\|", -1)[1].strip())
                .collect(Collectors.toMap(
                        name -> name.contains(" — ") ? name.substring(0, name.indexOf(" — ")) : name,
                        name -> name,
                        (first, second) -> {
                            throw new AssertionError("two rows of the main table share the name " + first);
                        },
                        TreeMap::new));
        assertThat(STORE_ROWS)
                .as("a row is a store row or holds its own copies, not both")
                .doesNotContainAnyElementsOf(OUTSIDE_ROWS.keySet());
        assertThat(new TreeSet<>(Stream.concat(STORE_ROWS.stream(), OUTSIDE_ROWS.keySet().stream())
                        .collect(Collectors.toSet())))
                .as("every row of the main table, and no other, says which dependent kinds it holds")
                .containsExactlyElementsOf(rows.keySet());
        STORE_ROWS.forEach(row -> assertThat(CODE_SPAN.matcher(rows.get(row)).results())
                .as("the store row %s names a store of the inventory", row)
                .anySatisfy(span -> assertThat(stores).contains(span.group(1))));
        Set<CascadeDependent> held = OUTSIDE_ROWS.values().stream()
                .flatMap(Set::stream)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(CascadeDependent.class)));
        assertThat(held)
                .as("the kinds that live outside PostgreSQL are the kinds that a row outside the inventory holds")
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(CascadeDependent.values())
                        .filter(kind -> kind.home() == CascadeDependent.Home.OUTSIDE)
                        .toList());
    }

    private static Set<String> mapStores() throws IOException {
        String map = Files.readString(MAP);
        int start = map.indexOf(INVENTORY);
        assertThat(start).as("the store inventory of the person-data map").isNotNegative();
        return map.substring(start + INVENTORY.length())
                .stripLeading()
                .lines()
                .takeWhile(line -> line.startsWith("|"))
                .filter(line -> line.startsWith("| `"))
                .flatMap(line -> CODE_SPAN.matcher(line.split("\\|", -1)[1]).results())
                .map(match -> match.group(1))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static boolean isEnabledTest(Method method) {
        return (method.isAnnotationPresent(Test.class) || method.isAnnotationPresent(ParameterizedTest.class))
                && !method.isAnnotationPresent(Disabled.class);
    }
}
