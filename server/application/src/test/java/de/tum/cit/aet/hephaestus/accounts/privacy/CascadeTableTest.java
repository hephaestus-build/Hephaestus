package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CascadeCause;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CascadeDependent;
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

        /** The turn stops in the transaction of the cause and stores nothing more. */
        STOP,

        /** The turn stores nothing of what it produced after the cause. */
        DISCARD,

        /** Every server drops the dependent from its memory when it hears of the committed cause. */
        EVICT,

        /**
         * A pending effect whose lane reads its source after the cause commits sends nothing: the lane withdraws it, and
         * its end deletes it.
         */
        WITHDRAW,

        /** The credentials of the dependent are revoked in the transaction of the cause. */
        REVOKE,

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

    private static final String ENTRIES = "mentor.conversation.ConversationEntryServiceIntegrationTest#";
    private static final String LEDGER = "mentor.conversation.ConversationLedgerConcurrencyIntegrationTest#";
    private static final String TURNS = "mentor.conversation.ConversationTurnServiceIntegrationTest#";
    private static final String CONTROLLER = "mentor.conversation.ConversationControllerIntegrationTest#";
    private static final String RETENTION = "mentor.conversation.ConversationRetentionIntegrationTest#";
    private static final String CONTEXT = "mentor.conversation.ConversationContextChangesTest#";
    private static final String PERSON_ERASURE = "accounts.privacy.ConversationTurnPersonErasureIntegrationTest#";
    private static final String SANDBOX_ERASURE = "accounts.privacy.ConversationSandboxErasureIntegrationTest#";
    private static final String SLACK = "mentor.slack.conversation.SlackConversationProjectorIntegrationTest#";
    private static final String SANDBOX_RUNS = "mentor.conversation.host.TurnSandboxRunKindIntegrationTest#";
    private static final String DERIVED_RESULTS = "reviews.adapter.ProviderDerivedErasureIntegrationTest#";
    private static final String BASIS = "mentor.conversation.ConversationBasisIntegrationTest#";
    private static final String CLAIMED = "accounts.privacy.ClaimedFeedbackAnswerErasureIntegrationTest#";
    private static final String OUTLINE_SOURCE = "mentor.conversation.OutlineSourceErasureIntegrationTest#";
    private static final String TEAM = "mentor.conversation.TeamMessageRedactionIntegrationTest#";
    private static final String GUIDANCE = "mentor.advice.TeamAdvicePersonDataIntegrationTest#";

    private static final String EXPORTS = "accounts.auth.export.AccountExportMessageErasureIntegrationTest#";
    private static final String RESTORE = "accounts.privacy.ErasureRecoveryRestoreIntegrationTest#";

    private static final String DELETE_PROOF =
            ENTRIES + "shouldEraseEverySummaryAndSearchResultOfAMessageWhenTheDeveloperDeletesIt";
    private static final String DISCONNECT_PROOF =
            RETENTION + "shouldEraseEveryCopyingToolResultWhenTheSlackContentIsErased";
    private static final String SLACK_ENTRIES_PROOF =
            ENTRIES + "shouldEraseEverySlackMessageAndStopSlackTurnsWhenSlackContentIsErased";
    private static final String COPY_ERASURE_PROOF =
            PERSON_ERASURE + "shouldEraseTheSummaryInAnotherPersonsConversationThatCoversACopyOfTheErasedPersonsData";
    private static final String OWN_ERASURE_PROOF =
            PERSON_ERASURE + "shouldDiscardTheRunningTurnOfADeveloperWhoseErasureRuns";
    private static final String WITHDRAW_PROOF =
            SLACK + "shouldWithdrawThePendingReplyAndSendNothingWhenItsQuestionIsRemoved";
    private static final String REVOCATION_PROOF =
            SANDBOX_RUNS + "shouldRevokeTheWorkspacesConversationSandboxInTheAccessChangeTransaction";
    private static final String NARROWING_PROOF =
            CONTEXT + "shouldTellTheWorkersOfTheWorkspaceWhenWhatItsTurnsMayReadChanges";
    private static final String AI_CHOICE_PROOF =
            SANDBOX_RUNS + "shouldRevokeTheSandboxAndRefuseTheRunningAttemptWhenTheDeveloperChangesTheirAiChoice";
    private static final String WIRED_REVOCATION_PROOF =
            SANDBOX_RUNS + "shouldRevokeTheSandboxAndRefuseTheRunningAttemptWhenAnAccessChangeIsAnnounced";

    /** How each source erasure changes the context, which revokes the workspace's conversation sandboxes. */
    private static final String CONTEXT_CHANGING_ERASURES = "A disconnect of an active connection"
            + " (ConnectionLifecycle), a channel erasure, an SCM mirror erasure, a repository removal and a"
            + " withdrawal of a repository's kept work announce the change. Each change revokes the workspace's"
            + " conversation sandboxes. A document that Outline deleted, alone or with its collection, or that an"
            + " admin's collection removal erased, revokes the sandboxes of the accounts whose turns read it"
            + " (ConversationSourceErasure).";

    /** Each source erasure's context change and the revocation that a change makes. */
    private static final List<String> CONTEXT_CHANGE_PROOFS = List.of(
            "connections.connection.ConnectionErasuresTest#"
                    + "shouldHoldEveryOwnerThenFenceThenEraseTheResultsBeforeTheirSources",
            "mentor.slack.channel.SlackChannelConsentServiceTest#"
                    + "transitionToRevoked_tellsRunningTurnsTheContextChanged",
            "work.outline.collection.OutlineCollectionAdminServiceTest#"
                    + "delete_erasesTheCollectionsDocuments_andTheRegistryRow",
            "work.scm.workspace.ScmWorkspaceContentEraserTest#"
                    + "erase_publishesTheDerivedRowEventBeforeDroppingTheItemsItPointsAt",
            "work.scm.domain.item.ScmRepositoryItemLifecycleIntegrationTest#"
                    + "shouldRemoveTheItemBeforeDeletingTheLastMonitoredRepository",
            NARROWING_PROOF,
            REVOCATION_PROOF,
            WIRED_REVOCATION_PROOF,
            SANDBOX_RUNS + "shouldRevokeTheSandboxAndRefuseTheRunningAttemptWhenARepositoryIsWithdrawn",
            OUTLINE_SOURCE + "shouldStoreNoWordsOfAnAttemptWhoseDocumentIsTombstonedBeforeItEnds");

    /** Every server drops the partial answers of a workspace whose context changed, and so does every stream. */
    private static final List<String> PARTIAL_DROPPED = List.of(
            "mentor.conversation.ConversationTurnProgressTest#shouldDropThePartialAnswersOfAChangedWorkspaceAndKeepOnlyTheFeedbackTheyCalled",
            "mentor.conversation.web.ConversationLiveHubTest#shouldSendNoPartialAnswerReadBeforeAContextChangeAfterIt",
            SANDBOX_RUNS + "shouldAnswerBusyWhileAnErasureHoldsTheWorkspacesContextFence",
            SANDBOX_RUNS + "shouldAdmitNoModelCallAfterAContextChangeRevokedTheSandbox");

    private static final String PARTIAL_REVOKED = "The context change revokes the sandboxes, so the attempt writes no"
            + " later frame, and its feedback calls stay for the settlement of its end.";

    /** The gap of every stored dependent under a narrowing: #4907 owns the authorization generations of ADR 0134. */
    private static final String NARROWING_GAP =
            "Gap, owned by #4907: narrowing changes no stored entry, so a turn of the"
                    + " conversation can read the copy again. The authorization generations of ADR 0134 make it stale on read.";

    private static final String PROVIDER = "A completed request to the model provider cannot be retracted. The"
            + " provider's terms bound its copy (personal-data map, configured LLM provider).";

    private static final String BACKUPS = "A backup keeps its copy until the backup expires. A restore reapplies the"
            + " message deletions and person erasures that its recovery manifest names before it serves data (ADR 0128"
            + " decision 9).";

    /** What a ready export holds, and how long. */
    private static final String EXPORT = "A ready export holds the account's unredacted questions, answers and"
            + " digests as they were when it was built, without tool results. It keeps them until its download window"
            + " ends, 48 hours after it was ready. When the conversation redacts or deletes one of them earlier, the"
            + " export expires and loses its content in the same transaction.";

    private static final String POSTED = "Only a person's erasure deletes a message that Hephaestus posted in Slack."
            + " Otherwise the provider keeps its copy, and removal goes through the operator path (personal-data map,"
            + " delivery destination).";

    static final List<Cell> CELLS = List.of(
            // CONVERSATION_COPY
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.CONVERSATION_COPY,
                    Action.ERASE,
                    List.of(
                            DELETE_PROOF,
                            ENTRIES + "shouldEraseEverySummaryAndSearchResultOfAMessageWhenItsRetentionEnds",
                            LEDGER
                                    + "shouldEraseWhatAnEndingTurnStoresWhenTheDeveloperDeletesTheQuotedMessageMeanwhile",
                            ENTRIES + "shouldRefuseToStoreASearchResultWhenTheDeveloperDeletedTheQuotedMessageFirst"),
                    ""),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.CONVERSATION_COPY,
                    Action.KEEP,
                    List.of(
                            DISCONNECT_PROOF,
                            "mentor.conversation.ConversationContextPathBuilderIntegrationTest#"
                                    + "shouldStoreAndReplayTheNoteOfAContextToolResultWhenTheAgentSentItsOutput",
                            "mentor.conversation.ConversationContextPathBuilderIntegrationTest#"
                                    + "shouldReplayAResultThatAnOlderServerStoredWithItsOutputAsItsNote",
                            "mentor.conversation.ConversationContextPathBuilderIntegrationTest#"
                                    + "shouldStartTheNextTurnFromTheQuestionWhenTheTurnSummarizedWhatItHadRead",
                            "mentor.conversation.StoredToolOutputMigrationTest#"
                                    + "shouldReplaceEachStoredOutputByTheNoteThatTheServerWrites",
                            "mentor.conversation.StoredToolOutputMigrationTest#"
                                    + "shouldReplaceEachSummaryAndChangeNoOtherRow"),
                    "A Slack disconnect erases every tool result that could have copied a message. A turn stores a"
                            + " context tool's result as its note, never its output, and this release's path renders an"
                            + " older row's output as its note (ADR 0154). A turn stores no summary that it wrote after"
                            + " its question, because that summary can quote an output. A running turn stores no summary after the"
                            + " erasure commits, because its sandbox is revoked. The upgrade replaced the outputs"
                            + " and the summaries that an earlier release stored (ADR 0154, decision 5)."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.CONVERSATION_COPY,
                    Action.KEEP,
                    List.of(
                            COPY_ERASURE_PROOF,
                            PERSON_ERASURE + "shouldEraseTheToolResultsOfTurnsThatRanWhileTheErasureFailedAndResumed",
                            PERSON_ERASURE + "shouldDeleteTheSummaryAndSearchResultOfTheErasedDevelopersConversation",
                            "accounts.privacy.PersonOutlineCopiesIntegrationTest#outlineErasureStateTable"),
                    "The erasure redacts every copying tool result of the person's workspaces, with the summaries that"
                            + " cover one, and deletes the person's own conversations."),
            new Cell(CascadeCause.NARROWING, CascadeDependent.CONVERSATION_COPY, Action.KEEP, List.of(), NARROWING_GAP),
            // ANSWERING_TURN
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.ANSWERING_TURN,
                    Action.STOP,
                    List.of(
                            CONTROLLER + "shouldEraseTheMessageAndStopItsTurnWhenTheDeveloperDeletesTheirQuestion",
                            TURNS
                                    + "shouldStoreNothingOfTheTurnWhenTheDeveloperDeletedTheQuestionWhileHephaestusAnswered"),
                    "A running reply that could read the removed message stops even when its own question is recent."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.ANSWERING_TURN,
                    Action.DISCARD,
                    Stream.concat(CONTEXT_CHANGE_PROOFS.stream(), Stream.of(SLACK_ENTRIES_PROOF))
                            .toList(),
                    CONTEXT_CHANGING_ERASURES + " The revocation refuses the attempt's next write, and a Slack"
                            + " disconnect also stops every Slack turn. The revocation waits for a write in flight,"
                            + " which commits before the erasure."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.ANSWERING_TURN,
                    Action.DISCARD,
                    List.of(
                            OWN_ERASURE_PROOF,
                            PERSON_ERASURE
                                    + "shouldStoreNoConversationOrQuestionOfADeveloperWhoseErasureCameAfterTheAdmission"),
                    ""),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.ANSWERING_TURN,
                    Action.DISCARD,
                    List.of(NARROWING_PROOF, AI_CHOICE_PROOF, REVOCATION_PROOF, WIRED_REVOCATION_PROOF),
                    "The sandbox revocation is the fence: the attempt's next write is refused."),
            // PARTIAL_ANSWER
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.PARTIAL_ANSWER,
                    Action.EVICT,
                    List.of(
                            "mentor.conversation.host.TurnSandboxRunKindIntegrationTest#shouldFenceBothReplicasWhenConversationHistoryIsRemoved"),
                    "An epoch check also rejects old partials while a replica has yet to hear the removal."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.PARTIAL_ANSWER,
                    Action.EVICT,
                    PARTIAL_DROPPED,
                    PARTIAL_REVOKED),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.PARTIAL_ANSWER,
                    Action.EVICT,
                    PARTIAL_DROPPED,
                    "The erasure step holds the context fence of each workspace it selects, so a frame there is"
                            + " refused while it runs. " + PARTIAL_REVOKED),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.PARTIAL_ANSWER,
                    Action.EVICT,
                    PARTIAL_DROPPED,
                    PARTIAL_REVOKED),
            // DERIVED_ANSWER
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.DERIVED_ANSWER,
                    Action.KEEP,
                    List.of(
                            DELETE_PROOF,
                            BASIS + "shouldEraseEveryEntryDerivedFromAMessageWhenTheDeveloperDeletesIt",
                            RETENTION
                                    + "shouldEraseACopyingToolResultWithTheSlackRetentionAndKeepTheMessagesAndOtherResults"),
                    "The developer's delete erases every answer whose attempt read the message, through the context or a"
                            + " search, and every answer derived from those. An entry whose retention ends leaves the"
                            + " answers that used it to the"
                            + " conversation retention (personal-data map, conversations). An answer written before"
                            + " attempts recorded their basis has unknown sources: it stays app history, and"
                            + " Hephaestus never reads it again."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.DERIVED_ANSWER,
                    Action.KEEP,
                    List.of(
                            BASIS + "shouldEraseAnAppAnswerDerivedFromASlackAnswerWhenSlackIsDisconnected",
                            BASIS + "shouldEraseTheAnswersThatUsedACopyingToolResultWhenSlackIsDisconnected",
                            BASIS + "shouldEraseTheAnswersThatUsedACopyingToolResultWhenASlackChannelIsErased",
                            BASIS + "shouldEraseTheAnswersThatUsedACopyingToolResultWhenAChannelErasureIsReplayed",
                            BASIS + "shouldKeepAnAnswerFromBeforeTheChannelWasReadWhenASlackChannelIsErased",
                            CLAIMED + "shouldRedactTheAnswersThatShowedFeedbackWhenItsSourceIsWithdrawn",
                            OUTLINE_SOURCE + "shouldEraseTheAnswersThatReadADocumentWhenItIsTombstoned",
                            OUTLINE_SOURCE + "shouldEraseTheAnswersThatReadADocumentWhenItsCollectionIsRemoved",
                            OUTLINE_SOURCE + "shouldEraseTheAnswersThatReadADocumentWhenAnAdminDisconnectsOutline"),
                    "A Slack disconnect erases every entry written in Slack and every tool result that could have"
                            + " copied a message, and a channel erasure erases those tool results, each with the answers"
                            + " written after such a result and every answer whose basis read one of them. A withdrawal"
                            + " that deletes results (an SCM mirror erasure, an Outline or Slack disconnect, a channel"
                            + " erasure) erases the answers that showed feedback based on them, with what derives from"
                            + " those. An Outline tombstone,"
                            + " collection removal or disconnect erases every entry of an attempt that opened the"
                            + " archive file that held the document, with what derives from those. Stated limit"
                            + " (docs/user/privacy.mdx, Your conversation): a repository removal and the end of attached"
                            + " team evidence erase no answer that a person already has, and an"
                            + " Outline removal erases no answer that read only a result or feedback file of the"
                            + " document. Such an answer keeps the conversation retention (personal-data map,"
                            + " conversations)."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.DERIVED_ANSWER,
                    Action.KEEP,
                    List.of(
                            PERSON_ERASURE + "shouldEraseTheToolResultsOfTurnsThatRanWhileTheErasureFailedAndResumed",
                            PERSON_ERASURE + "shouldEraseAnAnswerThatUsesEarlierContextWithoutAnotherToolCall",
                            PERSON_ERASURE + "shouldEraseTheAnswerAfterAToolResultThatTheRetentionErased",
                            PERSON_ERASURE + "shouldEraseTheAnswersWhereAChannelOfThePersonsSlackWasRead",
                            "accounts.privacy.PersonOutlineCopiesIntegrationTest#outlineErasureStateTable",
                            CLAIMED + "shouldRedactALaterAnswerThatReadTheMessageWhichShowedTheFeedback",
                            "accounts.privacy.PersonOutlineCopiesIntegrationTest#shouldEraseALaterAnswerThatReadAnErasedOutlineCopy"),
                    "The answers of turns that read the person's data are erased, with every answer whose basis read"
                            + " one of them or a feedback copy about the person. An"
                            + " answer written before attempts recorded their basis has unknown sources: it stays app"
                            + " history, and Hephaestus never reads it again."),
            new Cell(CascadeCause.NARROWING, CascadeDependent.DERIVED_ANSWER, Action.KEEP, List.of(), NARROWING_GAP),
            // SLACK_POST
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.SLACK_POST,
                    Action.WITHDRAW,
                    List.of(
                            WITHDRAW_PROOF,
                            SLACK + "shouldFailUnsentFeedbackEvenWhenItsQuestionOrSlackDestinationIsGone",
                            SLACK + "shouldTakeAnAnswerBackOnceWhenItsQuestionIsDeletedDuringTheSettlement",
                            SLACK + "shouldSendNothingWhenTheDeveloperDeletesAMessageThatTheWaitingAnswerRead"),
                    "A post that ended with an unknown outcome is taken back in a transaction of its own, after"
                            + " the cause commits. A delete of an earlier message redacts the waiting reply's answer that read it,"
                            + " in the tree that the send admission shares, so the admission refuses and the reply is"
                            + " withdrawn."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.SLACK_POST,
                    Action.KEEP,
                    List.of(WITHDRAW_PROOF),
                    "A disconnect withdraws the pending replies of the Slack entries that it erases. Another source"
                            + " erasure removes no entry that a post replies to."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.SLACK_POST,
                    Action.KEEP,
                    List.of(
                            SLACK + "shouldEraseThePendingPayloadAndSendNothingAfterErasure",
                            SLACK + "shouldWithdrawThePendingReplyAndPostNoFailureWhenItsAnswerIsRedacted",
                            SLACK + "shouldForgetTheDeliveredReplyWhenItsAnswerIsRedacted"),
                    "The erased person's own pending posts are deleted. A pending reply in another person's Slack"
                            + " conversation whose answer the erasure redacts is withdrawn, not posted as a failure. Its"
                            + " ended reply is forgotten with the answer."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.SLACK_POST,
                    Action.KEEP,
                    List.of(),
                    "No narrowing path changes a pending post: a narrowing revokes sandboxes only."),
            // POSTED_SLACK_MESSAGE
            new Cell(CascadeCause.REMOVAL, CascadeDependent.POSTED_SLACK_MESSAGE, Action.KEEP, List.of(), POSTED),
            new Cell(
                    CascadeCause.SOURCE_ERASURE, CascadeDependent.POSTED_SLACK_MESSAGE, Action.KEEP, List.of(), POSTED),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.POSTED_SLACK_MESSAGE,
                    Action.DELETE,
                    List.of("accounts.privacy.UnconfirmedConversationCopyErasureIntegrationTest"
                            + "#shouldDeleteAListedReplyBeforeTheErasureCompletes"),
                    "A person's erasure deletes the replies that it lists: those that showed feedback about the person"
                            + " (#5447). A reply that Hephaestus cannot delete is listed for the administrator, and the"
                            + " erasure completes only after the administrator resolves it. Hephaestus's other answers in"
                            + " the person's own DM stay in Slack (#5842)."),
            new Cell(CascadeCause.NARROWING, CascadeDependent.POSTED_SLACK_MESSAGE, Action.KEEP, List.of(), POSTED),
            // SANDBOX
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.SANDBOX,
                    Action.REVOKE,
                    List.of(
                            "mentor.conversation.host.TurnSandboxRunKindIntegrationTest#shouldFenceBothReplicasWhenConversationHistoryIsRemoved"),
                    ""),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.SANDBOX,
                    Action.REVOKE,
                    CONTEXT_CHANGE_PROOFS,
                    CONTEXT_CHANGING_ERASURES),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.SANDBOX,
                    Action.DELETE,
                    List.of(SANDBOX_ERASURE
                            + "shouldAcknowledgeOnlyAfterPhysicalCopiesAreGoneAndKeepOtherWorkspacesAndReviews"),
                    ""),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.SANDBOX,
                    Action.REVOKE,
                    List.of(NARROWING_PROOF, AI_CHOICE_PROOF, REVOCATION_PROOF, WIRED_REVOCATION_PROOF),
                    ""),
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
                    Action.ERASE,
                    List.of(
                            EXPORTS + "shouldExpireOnlyTheReadyExportOfTheOwnerWhoseMessageIsErased",
                            EXPORTS + "shouldLeaveNoMessageOfADeletedConversationInAnyExport"),
                    ""),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.EXPORT,
                    Action.KEEP,
                    List.of(),
                    EXPORT + " An app reply that repeats an erased source and that the erasure does not redact stays"
                            + " in the conversation and in the export."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.EXPORT,
                    Action.ERASE,
                    List.of(PERSON_ERASURE
                            + "shouldExpireTheReadyExportOfAConversationTheErasureRedactsAndKeepAnUnrelatedOne"),
                    "The erased person's own exports go with the account."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.EXPORT,
                    Action.KEEP,
                    List.of(),
                    EXPORT + " A narrowing changes no message."),
            // PRACTICE_RESULT
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.PRACTICE_RESULT,
                    Action.KEEP,
                    List.of(),
                    "A practice result is about a provider item's work, such as a Slack thread, not about a"
                            + " conversation entry. Removing an entry changes no result."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.PRACTICE_RESULT,
                    Action.KEEP,
                    List.of(
                            "mentor.slack.events.SlackIngestServiceTest#"
                                    + "eraseChannel_revokesConsentErasesDerivedFeedbackAndDeletesStoredContentPromptly",
                            DERIVED_RESULTS + "shouldEraseOnlyTheRowsOfTheEndedWorkUnlessItsToolDeletedIt",
                            DERIVED_RESULTS + "shouldEraseOnlyTheRowsOfTheWorkThatTheEndedConnectionBrought"),
                    "A Slack channel erasure, a Slack disconnect, an Outline disconnect and an SCM mirror erasure"
                            + " delete the results about their work, with the feedback based on them and the"
                            + " scan-report members that name them (DerivedResultEraser). An Outline collection removal"
                            + " does this for the documents whose rows it deletes. A document that Outline deleted and"
                            + " a repository removal keep the results about the work, which follow the feedback"
                            + " retention (personal-data map, practice proof)."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.PRACTICE_RESULT,
                    Action.ERASE,
                    List.of(
                            "accounts.privacy.AccountErasureIntegrationTest"
                                    + "#shouldEraseNotMetResultsAndTheirProblemsWithoutTouchingAnotherPersonsResult",
                            "reviews.scan.ScanReportIntegrationTest"
                                    + "#erasureRemovesProofReferencesAndKeepsLabelledCloseCounts"),
                    "The person's own results go, with their problems, their feedback and the scan-report"
                            + " references to them. Another person's result loses the proof that names the person."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.PRACTICE_RESULT,
                    Action.KEEP,
                    List.of(),
                    "A narrowing keeps the source, so the results about its work stay: a stopped repository keeps"
                            + " its indexed work, and a paused channel consent or an AI-choice change removes no"
                            + " result."),
            // TEAM_MENTOR_MESSAGE
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.TEAM_MENTOR_MESSAGE,
                    Action.KEEP,
                    List.of(),
                    "No team message rests on an entry of a conversation: its sources are a team's own records."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.TEAM_MENTOR_MESSAGE,
                    Action.KEEP,
                    List.of(),
                    "A source erasure deletes results of provider, chat and document items only, and a team result"
                            + " link names a submitted team version. Gap, owned by #5441: a message that rests only on a"
                            + " team review of other work keeps its content."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.TEAM_MENTOR_MESSAGE,
                    Action.ERASE,
                    List.of(
                            TEAM + "shouldEmptyWhatRestsOnAMembersMessageWhenTheMemberIsErased",
                            TEAM + "shouldKeepResultAndReviewCitersWhenTheSubmitterIsErased"),
                    "The erased member's messages redact every mentor message that rests on them. The member's"
                            + " submitted versions stay with the team, so what rests on them and their results stays."
                            + " Another member's own message stays, as does a message that rests only on a decision"
                            + " that the person recorded. The ids of a choice's problem stay."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.TEAM_MENTOR_MESSAGE,
                    Action.KEEP,
                    List.of(),
                    "The source stays. A team removal withdraws versions, which redacts what rests on them. A leave"
                            + " keeps the member's versions."),
            // TEAM_GUIDANCE
            new Cell(
                    CascadeCause.REMOVAL,
                    CascadeDependent.TEAM_GUIDANCE,
                    Action.KEEP,
                    List.of(),
                    "Team guidance rests on team results and team decisions, never on an entry of a conversation."),
            new Cell(
                    CascadeCause.SOURCE_ERASURE,
                    CascadeDependent.TEAM_GUIDANCE,
                    Action.KEEP,
                    List.of(),
                    "A source erasure deletes results of provider, chat and document items only, and a team guidance"
                            + " source names a result of a submitted team version."),
            new Cell(
                    CascadeCause.ERASURE,
                    CascadeDependent.TEAM_GUIDANCE,
                    Action.ERASE,
                    List.of(
                            GUIDANCE + "shouldListAndRedactTheGuidanceThatRestsOnThePersonsVersion",
                            GUIDANCE + "shouldRedactGuidanceThatRestsOnThePersonsVersionAndAnotherMembers"),
                    "Each revision with text that rests on a version that the person submitted loses its text and"
                            + " keeps its row. Another member's guidance stays, as does guidance that rests only on team"
                            + " decisions."),
            new Cell(
                    CascadeCause.NARROWING,
                    CascadeDependent.TEAM_GUIDANCE,
                    Action.KEEP,
                    List.of(),
                    "A narrowing keeps the source, so the guidance that rests on it stays."));

    /**
     * The rows of the person-data map's main table that hold copies of their own, such as a copy outside PostgreSQL,
     * keyed by the row's name, with the dependent kinds each holds.
     */
    static final Map<String, Set<CascadeDependent>> OUTSIDE_ROWS = Map.ofEntries(
            Map.entry("PostgreSQL personal goal", EnumSet.noneOf(CascadeDependent.class)),
            // One column of the workspace row, which the inventory already decides for: no copy lives elsewhere.
            Map.entry("PostgreSQL workspace support resources", EnumSet.noneOf(CascadeDependent.class)),
            // A restore check records a provider target and times. It carries no words or account.
            Map.entry("PostgreSQL restore checks", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL erasure reply deletes", EnumSet.noneOf(CascadeDependent.class)),
            // A removal names the mentor's post by workspace, effect id and Slack locator: no words and no account.
            Map.entry("PostgreSQL erasure removals", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL product feedback cleanup", EnumSet.noneOf(CascadeDependent.class)),
            // A team's ordering lock: workspace and team IDs only.
            Map.entry("PostgreSQL mentor team ordering", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL retained occasion evidence", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Temporary review capture and context copies", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry(
                    "Server-local repository mirrors, checkout caches and attempt folders",
                    EnumSet.noneOf(CascadeDependent.class)),
            Map.entry(
                    "Research datasets outside the instance database, held by the research team at `[location]`",
                    EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Configured LLM provider", EnumSet.of(CascadeDependent.MODEL_PROVIDER_COPY)),
            Map.entry("Product feedback model provider", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry(
                    "GitHub product feedback repositories, public and private", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("GitHub/GitLab/Slack delivery destination", EnumSet.of(CascadeDependent.POSTED_SLACK_MESSAGE)),
            Map.entry("Application metrics", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Optional trace export and log collection", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("External avatar hosts and browser caches", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Container logs and support bundles", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("PostgreSQL and filesystem backups", EnumSet.of(CascadeDependent.BACKUP)),
            Map.entry("S3 privacy journal objects", EnumSet.noneOf(CascadeDependent.class)),
            Map.entry("Conversation sandboxes", EnumSet.of(CascadeDependent.SANDBOX)));

    /**
     * The rows of the person-data map's main table whose copies are the stores that they name, keyed by the row's name.
     * Every row of the main table is here or in {@link #OUTSIDE_ROWS}, so a new row decides, also when it names a known
     * store.
     */
    static final Set<String> STORE_ROWS = Set.of(
            "PostgreSQL GitHub App installations",
            "PostgreSQL MCP client grants",
            "PostgreSQL Mentoring Plans",
            "PostgreSQL own changes to a Mentoring Plan",
            "PostgreSQL Outline mirror",
            "PostgreSQL SCM mirror",
            "PostgreSQL Slack mirror",
            "PostgreSQL Slack personal context grants",
            "PostgreSQL Slack reply coverage",
            "PostgreSQL `agent_run`",
            "PostgreSQL `llm_usage_event`",
            "PostgreSQL account passkeys",
            "PostgreSQL account, identity and authentication rows",
            "PostgreSQL captured work for a private review",
            "PostgreSQL commit link corrections",
            "PostgreSQL contributor profiles",
            "PostgreSQL conversations",
            "PostgreSQL durable work",
            "PostgreSQL host pairing requests",
            "PostgreSQL installed-client sessions",
            "PostgreSQL instance-administration records",
            "PostgreSQL mentor check-ins",
            "PostgreSQL mentor contact settings",
            "PostgreSQL mentor control",
            "PostgreSQL mentor effects",
            "PostgreSQL mentor intake",
            "PostgreSQL mentor places",
            "PostgreSQL notification subscriptions",
            "PostgreSQL operation history",
            "PostgreSQL outbox",
            "PostgreSQL practice proof",
            "PostgreSQL practice versions",
            "PostgreSQL product feedback",
            "PostgreSQL product feedback choices",
            "PostgreSQL product feedback destinations",
            "PostgreSQL product feedback filing",
            "PostgreSQL product reviews",
            "PostgreSQL provider event inbox",
            "PostgreSQL recovery facts",
            "PostgreSQL repository readers",
            "PostgreSQL review feedback",
            "PostgreSQL runtime",
            "PostgreSQL sign-in rate limits",
            "PostgreSQL team discussion",
            "PostgreSQL team guidance",
            "PostgreSQL growth points",
            "PostgreSQL project teams",
            "PostgreSQL team placements",
            "PostgreSQL team decisions",
            "PostgreSQL submitted team work",
            "PostgreSQL support shares",
            "PostgreSQL transient composition",
            "PostgreSQL work-copy generations",
            "PostgreSQL work-place handoff");

    /**
     * The dependent kinds that each store of the person-data map holds. A store that holds none is in
     * {@link #NO_DEPENDENT}.
     */
    static final Map<String, Set<CascadeDependent>> DEPENDENT_STORES = Map.ofEntries(
            Map.entry(
                    "conversation_entry",
                    EnumSet.of(CascadeDependent.CONVERSATION_COPY, CascadeDependent.DERIVED_ANSWER)),
            Map.entry("conversation_entry_tool_result_copy", EnumSet.of(CascadeDependent.CONVERSATION_COPY)),
            Map.entry("conversation_entry_feedback_copy", EnumSet.of(CascadeDependent.DERIVED_ANSWER)),
            Map.entry("conversation_turn", EnumSet.of(CascadeDependent.ANSWERING_TURN)),
            Map.entry("agent_action", EnumSet.of(CascadeDependent.SLACK_POST)),
            Map.entry("account_export", EnumSet.of(CascadeDependent.EXPORT)),
            Map.entry("result", EnumSet.of(CascadeDependent.PRACTICE_RESULT)),
            Map.entry("feedback", EnumSet.of(CascadeDependent.PRACTICE_RESULT)),
            Map.entry("review_item", EnumSet.of(CascadeDependent.PRACTICE_RESULT)),
            Map.entry("team_message", EnumSet.of(CascadeDependent.TEAM_MENTOR_MESSAGE)),
            Map.entry("team_advice_revision", EnumSet.of(CascadeDependent.TEAM_GUIDANCE)));

    /**
     * The stores of the person-data map that hold no words of a conversation entry. A provider's own record of a Slack
     * message ({@code slack_message}, {@code provider_event}) is a source, not a copy of an entry: the Slack erasures
     * and the retentions delete it.
     */
    static final Set<String> NO_DEPENDENT = Set.of(
            "account",
            "account_feature",
            "account_public_activity_hidden_by_default",
            "activity_automation",
            "activity_event",
            "agent_run",
            "auth_event",
            "auth_rate_limit_bucket",
            "card_command",
            "client_session",
            "client_sign_in_handoff",
            "commit_contributor",
            "commit_file_change",
            "commit_identity_change",
            "composer_transcript_part",
            "config_audit_event",
            "config_audit_event_acting_account",
            "config_audit_event_membership_subject",
            "captured_version",
            "captured_work",
            "connection_audit",
            "consent_decision",
            "conversation",
            "event_publication",
            "feedback_basis",
            "feedback_copied_identity",
            "feedback_copy",
            "feedback_copy_location",
            "feedback_decision",
            "feedback_decision_actor",
            "feedback_response",
            "feedback_thread_resolution",
            "feedback_thread_resolution_actor",
            "git_commit",
            "git_commit_authored_content",
            "git_commit_committer",
            "git_repository_history",
            "github_installation",
            "github_installation_adopted",
            "github_installation_decider",
            "host_pairing",
            "identity",
            "identity_restriction",
            "installation_account",
            "instance_llm_settings",
            "instance_settings",
            "issue",
            "issue_assignee",
            "issue_comment",
            "issue_merger",
            "issued_jwt",
            "item_event",
            "item_event_evidence",
            "item_event_requester",
            "llm_usage_event",
            "mcp_client_grant",
            "membership",
            "mentor_attempt",
            "mentor_attempt_basis",
            "mentor_attempt_basis_edge",
            "mentor_check_in",
            "mentor_contact_settings",
            "mentor_effect",
            "mentor_event",
            "mentor_message",
            "mentor_owner",
            "mentor_place",
            "mentor_request",
            "mentor_source",
            "mentoring_plan_person",
            "mentoring_plan_person_milestone",
            "milestone",
            "notification_subscription",
            "oauth_state_nonce",
            "organization",
            "organization_membership",
            "outline_collection",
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
            "person_evidence_copy",
            "practice_version",
            "privacy_journal",
            "problem",
            "problem_lineage",
            "product_feedback",
            "product_feedback_consent",
            "product_feedback_destination",
            "product_feedback_filing",
            "product_feedback_resolver",
            "provider_event",
            "provider_event_replay",
            "pull_request_requested_reviewers",
            "pull_request_review",
            "pull_request_review_comment",
            "pull_request_review_thread",
            "reply_coverage",
            "repository",
            "repository_collaborator",
            "resource_reader",
            "research_disclosure",
            "research_disclosure_subject",
            "project_team_member",
            "project_team_placement",
            "team_decision",
            "team_join_block",
            "growth_point",
            "team_context",
            "team_element",
            "team_item_version",
            "team_snapshot",
            "migrated_result_text",
            "result_mark",
            "result_mark_created_actor",
            "result_mark_removed_actor",
            "review",
            "review_attempt_input",
            "review_batch",
            "review_composition_basis",
            "review_feedback",
            "review_item_copied_identity",
            "review_job",
            "review_schedule",
            "slack_channel_consent_event",
            "slack_message",
            "slack_monitored_channel",
            "slack_participant_consent",
            "slack_personal_context_grant",
            "slack_thread",
            "support_share",
            "support_share_received",
            "sync_job",
            "team",
            "team_membership",
            "team_repository_permission",
            "trial",
            "user",
            "workspace",
            "workspace_onboarding_settings",
            "work_copy_generation",
            "work_place_handoff");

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
