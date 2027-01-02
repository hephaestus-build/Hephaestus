package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyForm;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.LiveHead;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PostedComments;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.CopyCorrectionTransactions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.EarlierCommentReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackReadbackMeters;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendTransactions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.LookupPresence;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.PostedCopyCorrector;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public abstract class AbstractFeedbackDeliveryIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    protected VerifiedAccountAbsorption absorption;

    @Autowired
    protected FeedbackStoreService store;

    @Autowired
    protected FeedbackSendTransactions transactions;

    @Autowired
    protected CopyCorrectionTransactions corrections;

    @Autowired
    protected FeedbackVisibilityService visibility;

    @Autowired
    private ActiveConnections sourceConnections;

    @MockitoBean
    protected FeedbackGate gate;

    @MockitoBean
    ConversationReadinessQuery conversationReadiness;

    @Autowired
    protected FeedbackMarkListener feedbackMarks;

    @Autowired
    protected ActionExecutor executor;

    @Autowired
    protected AgentActions actions;

    @Autowired
    protected ApplicationContext context;

    private final Map<UUID, ActionAttempt> owners = new HashMap<>();

    protected UUID feedbackId;
    protected ReviewCheck supportingCheck;
    protected CommentTarget target;
    protected Provider provider;
    protected Sender sender;

    @BeforeEach
    void configureProvider() {
        when(gate.evaluate(any(), any())).thenAnswer(call -> {
            Feedback row = call.getArgument(0);
            boolean incorrect = basis.isIncorrect(row.getWorkspaceId(), row.getId());
            return new FeedbackCheck(
                    call.getArgument(1),
                    !incorrect,
                    incorrect ? FeedbackStopReason.CHECK_MARKED_INCORRECT : null,
                    Instant.now(),
                    new FeedbackCheckFacts(0, 0, true, true, true, true, incorrect, true, true, false));
        });
        // The page decides its unread pieces in one gate read; each piece gets the answer stubbed above.
        when(gate.evaluateAll(anyLong(), anyCollection(), any())).thenAnswer(call -> {
            Map<UUID, FeedbackCheck> checks = new LinkedHashMap<>();
            for (Feedback row : call.<Collection<Feedback>>getArgument(1))
                checks.put(row.getId(), gate.evaluate(row, call.getArgument(2)));
            return checks;
        });
        when(conversationReadiness.isReady(anyLong())).thenReturn(true);
        when(conversationReadiness.answers(anyLong(), anyLong())).thenReturn(true);
        when(gate.mode(any())).thenReturn(FeedbackMode.AUTOMATIC);
        prepareDelivery();
    }

    @Override
    protected Instant recordedAt() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    protected final void prepareDelivery() {
        supportingCheck = negativeCheck();
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        target = new CommentTarget(
                new CommentTarget.Item(workspace.getId(), itemId, "github.pull_request"),
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspace.getId(), "https://example.test", 1L),
                new CommentTarget.Version("v1", null));
        provider = new Provider();
        sender = newSender();
    }

    protected final SimpleMeterRegistry readbackRegistry = new SimpleMeterRegistry();

    protected Sender newSender() {
        return newSender(provider);
    }

    /** A sender that writes packages on work through {@code notes}, and everything else through this test's provider. */
    protected Sender newSender(InlineCommentWriter notes) {
        return newSender(notes, mock(SilentModeQuery.class));
    }

    /** A sender like {@link #newSender(InlineCommentWriter)} that reads Silent Mode from {@code silentMode}. */
    protected Sender newSender(InlineCommentWriter notes, SilentModeQuery silentMode) {
        var targets = spy(context.getBean(FeedbackTargetResolver.class));
        doReturn(target).when(targets).resolve(any());
        doAnswer(call -> call.getArgument(0)).when(targets).current(any());
        return newSender(notes, silentMode, targets);
    }

    /** A sender whose target resolver does not find the work any more. */
    protected Sender newSenderWithoutTarget() {
        var targets = new FeedbackTargetResolver(
                mock(WorkItems.class), mock(FeedbackReviews.class), mock(StoredWorkReads.class), mock(Evidence.class));
        return newSender(provider, mock(SilentModeQuery.class), targets);
    }

    protected Sender newSender(InlineCommentWriter notes, SilentModeQuery silentMode, FeedbackTargetResolver targets) {
        var corrector =
                new PostedCopyCorrector(copies, visibility, List.of(provider), List.of(provider), corrections, targets);
        return sender(
                new FeedbackSendService(
                        transactions,
                        targets,
                        List.of(notes),
                        corrector,
                        new FeedbackReadbackMeters(readbackRegistry, TestTool.catalog()),
                        silentMode,
                        Clock.systemUTC(),
                        new EarlierCommentReadback(feedback, copies, targets, earlierCommentReaders(), transactions)),
                notes);
    }

    /** The writers that read an earlier comment back. A test gives its own to script what the provider answers. */
    protected List<InlineCommentWriter> earlierCommentReaders() {
        return List.copyOf(context.getBeansOfType(InlineCommentWriter.class).values());
    }

    protected Sender sender(FeedbackSendService service, InlineCommentWriter notes) {
        return new Sender(service, notes);
    }

    /** Carries out a feedback's due send through this test's provider. */
    protected final class Sender {
        private final FeedbackSendService service;
        private final InlineCommentWriter notes;

        Sender(FeedbackSendService service, InlineCommentWriter notes) {
            this.service = service;
            this.notes = notes;
        }

        /**
         * Posts the planned comments as the last release did, when the due send is the one that it queued for them.
         * Anything else runs as the server runs it now.
         */
        public void send(long workspaceId, UUID feedbackId) {
            if (postsAsTheLastRelease(feedbackId)) postAsTheLastRelease(feedbackId, notes);
            else run(feedbackId);
        }

        /** Runs the due send as the executor would. */
        public void run(UUID feedbackId) {
            ActionTestSupport.runLane(executor, jdbc, executionLane(feedbackId), adapter());
        }

        FeedbackSendAdapter adapter() {
            return new FeedbackSendAdapter(
                    service, transactions, feedback, sourceConnections, mock(FeedbackRestoreCheck.class));
        }
    }

    private boolean postsAsTheLastRelease(UUID id) {
        long ws = workspace.getId();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM agent_action
                                WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND state = 'ADMITTED'
                                  AND operation = 'POST' AND payload ->> 'copyLane' IS NOT NULL)
                   AND COALESCE((SELECT bool_or(state = 'PLANNED') AND NOT bool_or(state = 'WRITE_STARTED')
                                   FROM comment_placement WHERE workspace_id = ? AND owner_id = ?), FALSE)
                """, Boolean.class, ws, "feedback:" + id + ":", ws, id));
    }

    private void postAsTheLastRelease(UUID id, InlineCommentWriter notes) {
        long ws = workspace.getId();
        var owner = claimSend(id);
        var row = feedback.findById(id).orElseThrow();
        var planned = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(ws, id).stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.PLANNED)
                .toList();
        var started = new AtomicBoolean();
        var written = notes.postPackage(target, batch(row, planned), (starting, answered) -> {
            transactions.receipt(ws, id, owner, answered);
            if (starting.isEmpty()) return true;
            if (started.getAndSet(true)) return EarlierFeedback.startWrite(context, ws, id, starting);
            return owner.fence().beginWrite(() -> EarlierFeedback.startWrite(context, ws, id, starting));
        });
        transactions.receipt(ws, id, owner, written.receipts());
        var check = transactions.finish(ws, id, owner);
        if (!(check instanceof ActionResult.Abandoned)) ActionTestSupport.record(context, owner, check);
    }

    private static CommentBatch batch(Feedback row, List<FeedbackCopy> planned) {
        SummaryComment summary = null;
        var notes = new ArrayList<InlineComment>();
        for (var copy : planned) {
            String marker = Objects.requireNonNull(copy.getWriteMarker());
            if (copy.getKind() == FeedbackCopyKind.SUMMARY)
                summary = new SummaryComment(
                        copy.getId(),
                        Objects.requireNonNull(row.getBody()),
                        Objects.requireNonNull(copy.getWriteKey()),
                        marker,
                        null,
                        row.getProvenance());
            else
                notes.add(new InlineComment(
                        copy.getId(),
                        new CommentAnchor(
                                Objects.requireNonNull(copy.getPath()),
                                copy.getStartLine(),
                                copy.getEndLine(),
                                CommentSides.forComment(copy.getSide())),
                        Objects.requireNonNull(copy.getBody()),
                        DeliveryKeys.workMarkerOf(marker)
                                .map(parts -> parts.key() + ":" + parts.part())
                                .orElseThrow(),
                        marker,
                        copy.getProvenance()));
        }
        return new CommentBatch(summary, notes);
    }

    protected void prepare(boolean note) {
        EarlierFeedback.write(context, workspace.getId(), reviewId, List.of(draft(note)));
        assertThat(current().getId()).isEqualTo(feedbackId);
    }

    protected FeedbackDraft draft(boolean note) {
        return draft(note, itemId);
    }

    protected FeedbackDraft draft(boolean note, long addressedItem) {
        UUID summary = FeedbackIds.copy(feedbackId, FeedbackCopyKind.SUMMARY, 0);
        var planned = new ArrayList<FeedbackCopyInput>();
        planned.add(new FeedbackCopyInput(
                summary, FeedbackCopyKind.SUMMARY, 0, null, null, null, null, null, summary.toString()));
        if (note) {
            UUID id = FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 1);
            planned.add(new FeedbackCopyInput(
                    id,
                    FeedbackCopyKind.LINE_NOTE,
                    1,
                    "Cover the failure case.",
                    "src/A.java",
                    10,
                    12,
                    FeedbackCopyInput.Side.OLD,
                    id.toString()));
        }
        return new FeedbackDraft(
                feedbackId,
                workspace.getId(),
                reviewId,
                addressedItem,
                developerId,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                "Add a focused regression test.",
                List.of(new FeedbackBasisInput(supportingCheck.getId(), null, 0)),
                planned,
                Map.of(),
                null);
    }

    /** Prepares the feedback for an author whom only a sync knows. {@link #claimAuthor} lets them sign in. */
    protected PersonIdentity prepareForAnUnclaimedAuthor() {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        developerId = unclaimedMember(identity);
        supportingCheck = negativeCheck();
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        prepare(false);
        return identity;
    }

    protected void claimAuthor(long claimed, PersonIdentity identity) {
        absorption.absorbUnclaimed(verifiedClaim(claimed, developerId, identity));
        developerId = claimed;
        assertThat(current().getDeveloperId()).isEqualTo(claimed);
    }

    /** The same person has a second account that only a sync knows, and it joins the claimed account too. */
    protected void claimAnotherAccountOfTheAuthor(long claimed) {
        // The claimed account has one identity of each provider, so the second account comes from another GitLab
        // server.
        var otherServer = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.example.org")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.org")));
        var identity = new PersonIdentity(
                Objects.requireNonNull(otherServer.getId()), UUID.randomUUID().toString(), null);
        absorption.absorbUnclaimed(verifiedClaim(claimed, unclaimedMember(identity), identity));
    }

    private long unclaimedMember(PersonIdentity identity) {
        long accountId = people.ensureHuman(identity, "Unclaimed author").requireAccountId();
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')",
                workspace.getId(),
                accountId);
        return accountId;
    }

    /** The on-work feedback of another review of the same work and person, with a summary copy. */
    protected Feedback onAnotherReview(FeedbackState state, FeedbackCopyState copyState) {
        var onWork = onAnotherReview(state);
        summary(onWork, copyState);
        return onWork;
    }

    protected Feedback onAnotherReview(FeedbackState state) {
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                review,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT));
        return feedback.saveAndFlush(Feedback.builder()
                .id(FeedbackIds.onWork(workspace.getId(), review, developerId))
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemKind(itemKind)
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(state)
                .body("Name the failure case.")
                .createdAt(AT)
                .deliveredAt(state == FeedbackState.DELIVERED ? AT : null)
                .build());
    }

    protected UUID mark(UUID checkId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " check_mark(id,workspace_id,check_id,kind,reason,created_by_id,created_at)"
                        + " VALUES (?,?,?,'INCORRECT','Review the basis.',?,now())",
                id,
                workspace.getId(),
                checkId,
                developerId);
        feedbackMarks.marked(
                new CheckMarkChanged(id, workspace.getId(), checkId, CheckMarkKind.INCORRECT, false, Instant.now()));
        return id;
    }

    protected void remove(UUID id) {
        UUID checkId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT check_id FROM check_mark WHERE id=? AND workspace_id=?", UUID.class, id, workspace.getId()));
        jdbc.update(
                "UPDATE check_mark SET removed_at=now(),removed_by_id=?,removal_reason='The basis"
                        + " is confirmed.' WHERE id=? AND workspace_id=?",
                developerId,
                id,
                workspace.getId());
        feedbackMarks.marked(
                new CheckMarkChanged(id, workspace.getId(), checkId, CheckMarkKind.INCORRECT, true, Instant.now()));
    }

    /** The summary and the second note rest on {@code other}. The first note rests on the supporting check. */
    protected void prepareSeparateSupport(ReviewCheck other) {
        prepare(supportOf(List.of(other), List.of(supportingCheck), List.of(other)), other);
    }

    protected static FeedbackCompositionTrace supportOf(
            List<ReviewCheck> summary, List<ReviewCheck> firstNote, List<ReviewCheck> secondNote) {
        return new FeedbackCompositionTrace(
                List.of(
                        copySupport(FeedbackCopyKind.SUMMARY, 0, summary),
                        copySupport(FeedbackCopyKind.LINE_NOTE, 1, firstNote),
                        copySupport(FeedbackCopyKind.LINE_NOTE, 2, secondNote)),
                List.of(),
                null,
                null);
    }

    private static FeedbackCompositionTrace.CopySupport copySupport(
            FeedbackCopyKind kind, int position, List<ReviewCheck> support) {
        return new FeedbackCompositionTrace.CopySupport(
                kind,
                position,
                support.stream()
                        .map(check -> new FeedbackCompositionTrace.Support(check.getId(), null))
                        .toList());
    }

    protected void prepare(FeedbackCompositionTrace trace, ReviewCheck other) {
        var base = draft(true);
        UUID second = FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 2);
        var copies = new ArrayList<>(base.copies());
        copies.add(new FeedbackCopyInput(
                second,
                FeedbackCopyKind.LINE_NOTE,
                2,
                "Name the second failure.",
                "src/B.java",
                3,
                3,
                FeedbackCopyInput.Side.NEW,
                second.toString()));
        EarlierFeedback.write(
                context,
                workspace.getId(),
                reviewId,
                List.of(new FeedbackDraft(
                        base.id(),
                        base.workspaceId(),
                        base.reviewId(),
                        base.itemId(),
                        base.developerId(),
                        base.destination(),
                        base.state(),
                        base.stopReason(),
                        base.body(),
                        List.of(
                                new FeedbackBasisInput(supportingCheck.getId(), null, 0),
                                new FeedbackBasisInput(other.getId(), null, 1)),
                        copies,
                        base.checks(),
                        trace)));
    }

    protected Feedback current() {
        return feedback.findById(feedbackId).orElseThrow();
    }

    protected List<FeedbackCopy> children() {
        return copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), feedbackId);
    }

    /** Withdraws the feedback as an earlier release did. */
    protected void withdraw() {
        EarlierDecisions.withdraw(context, workspace.getId(), feedbackId, developerId);
    }

    /** Restores the feedback as an earlier release did. */
    protected void restore() {
        EarlierDecisions.restore(context, workspace.getId(), feedbackId, developerId);
    }

    protected void due() {
        ActionTestSupport.due(jdbc, executionLane(feedbackId));
    }

    /** Claims the feedback's due send, as a process that then stops at any point would. */
    protected ActionAttempt claimSend(UUID id) {
        var attempt = ActionTestSupport.claimLane(jdbc, mapper, executionLane(id), context)
                .orElseThrow();
        // Writes on one work share a lane, so its head can belong to another feedback.
        assertThat(attempt.idempotencyKey()).startsWith("feedback:" + id + ":");
        return attempt;
    }

    /** The claimed send of a feedback, claimed on first use. */
    protected ActionAttempt owner(UUID id) {
        return owners.computeIfAbsent(id, this::claimSend);
    }

    /**
     * Settles a claimed send as its attempt would, and records the check as the executor would. An exhausted send is
     * on its last attempt.
     */
    protected void finishSend(UUID id, ActionAttempt owner, boolean exhausted) {
        if (exhausted) jdbc.update("UPDATE agent_action SET attempts = max_attempts WHERE id = ?", owner.id());
        ActionTestSupport.record(context, owner, transactions.finish(workspace.getId(), id, owner));
    }

    /**
     * Sends the summary, and the provider creates its comment, but the answer is lost. A person deletes the comment
     * before the readback, which then finds nothing.
     */
    protected void leaveSummaryThatNoReadFound() {
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        provider.summaryFailure = Failure.NONE;
        provider.physical.clear();
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
    }

    /** The previous release planned a copy again also when no read had found it, and left its write fence. */
    protected void retryAsThePreviousReleaseDid() {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'PLANNED' WHERE workspace_id = ? AND owner_id = ? AND state = 'FAILED'",
                        workspace.getId(),
                        feedbackId);
        jdbc.update(
                "UPDATE feedback SET state = 'READY', stop_reason = NULL WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                feedbackId);
    }

    protected void deletedOnWork(FeedbackCopy comment) {
        provider.physical.remove(comment.getId());
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> context.getBean(PostedComments.class)
                        .removed(workspace.getId(), itemId, List.of(Objects.requireNonNull(comment.getExternalRef()))));
        assertThat(children().stream()
                        .filter(copy -> copy.getId().equals(comment.getId()))
                        .findFirst()
                        .orElseThrow()
                        .getSeen())
                .isEqualTo("GONE");
    }

    /**
     * Moves the feedback's package writes back past {@code WRITE_SETTLED}, as if no request of them could land any
     * more, so readback may prove its copies absent.
     */
    protected void settledWrites() {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_sent_at = write_sent_at - interval '2 hours'"
                                + " WHERE owner_id = ? AND write_sent_at IS NOT NULL",
                        feedbackId);
    }

    /** Ends the lease of the feedback's running send, as if its process stopped. */
    protected void expireClaim() {
        ActionTestSupport.expireLease(jdbc, executionLane(feedbackId));
    }

    /** The admin gets one answer for each reason, so the rows show that the refused retry queued and changed nothing. */
    protected void refuseRetry(UUID id) {
        var before = copyProgress(id);
        assertThatThrownBy(() -> store.retry(workspace.getId(), id, developerId))
                .hasMessageContaining("This feedback cannot be retried.");
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, executionLane(id), context))
                .isEmpty();
        assertThat(copyProgress(id)).isEqualTo(before);
    }

    private List<Tuple> copyProgress(UUID id) {
        return copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), id).stream()
                .map(copy -> tuple(
                        copy.getId(),
                        copy.getState(),
                        copy.getWriteStartedAt(),
                        copy.getReadback(),
                        copy.getLastError()))
                .toList();
    }

    protected String executionLane(UUID id) {
        return ActionTestSupport.laneOf(jdbc, workspace.getId(), "feedback:" + id + ":")
                .orElse("feedback:" + id);
    }

    /** Queues a send that is due now, as an earlier release left it. */
    protected void queueSend(UUID id, FeedbackSendAction action) {
        jdbc.update("""
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state, payload,
                  subject_account_id, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                SELECT uuidv7(), f.workspace_id, 'WORK_COMMENT', ?, 'feedback:' || f.id,
                       'feedback:' || f.id || ':' || (SELECT count(*) + 1 FROM agent_action a
                                                       WHERE a.lane_key = 'feedback:' || f.id) || ':' || ?,
                       'v0:' || gen_random_uuid(), 'ADMITTED', jsonb_build_object('feedbackId', f.id), f.person_account_id, 8,
                       now() - interval '1 second', now(), now(), 'PRESENT', 'NOTHING'
                  FROM feedback f WHERE f.id = ?
                """, action.name(), action.name(), id);
    }

    /**
     * What the next provider write sees of the database. The write runs no transaction, and another connection can
     * take the developer's account row and every identity lock at once. Problems are recorded, not thrown, because a
     * send swallows an exception from the provider.
     */
    protected final class WriteCheck {
        final List<String> problems = new ArrayList<>();
        int calls;
        int identities;

        void observe() {
            calls++;
            if (TransactionSynchronizationManager.isActualTransactionActive()) problems.add("a transaction is active");
            // A failed statement aborts its transaction, so each probe has its own.
            otherConnection(() -> {
                try {
                    jdbc.queryForObject(
                            "SELECT id FROM account WHERE id = ? FOR UPDATE NOWAIT", Long.class, developerId);
                } catch (DataAccessException locked) {
                    problems.add("the account row is locked");
                }
            });
            otherConnection(() -> {
                for (var identity : jdbc.queryForList(
                        "SELECT p.type, p.server_url, i.provider_user_key FROM identity i"
                                + " JOIN integration_server p ON p.id = i.server_id WHERE i.account_id = ?",
                        developerId)) {
                    identities++;
                    var origin =
                            ScmOrigin.of((String) identity.get("server_url")).orElseThrow();
                    boolean free = Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT pg_try_advisory_xact_lock(hashtextextended("
                                    + "jsonb_build_array(CAST(? AS text), CAST(? AS text), CAST(? AS text))::text, 0))",
                            Boolean.class,
                            identity.get("type"),
                            origin,
                            identity.get("provider_user_key")));
                    if (!free) problems.add("an identity lock is held");
                }
            });
        }

        private void otherConnection(Runnable probe) {
            var other = new TransactionTemplate(transactionManager);
            other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            other.executeWithoutResult(status -> {
                probe.run();
                status.setRollbackOnly();
            });
        }
    }

    /** Observes the provider's next write. */
    protected WriteCheck observeNextWrite() {
        var check = new WriteCheck();
        provider.duringWrite = check::observe;
        return check;
    }

    protected enum Failure {
        NONE,
        LIMITED,
        BEFORE_CREATE,
        AFTER_CREATE
    }

    protected final class Provider implements SummaryCommentWriter, InlineCommentWriter {
        int summaryCreates, noteCreates, updates;
        final List<UUID> retracted = new ArrayList<>();
        final List<UUID> deleted = new ArrayList<>();

        /** The copies that a correction wrote to, in the order of the calls. */
        final List<UUID> corrected = new ArrayList<>();

        Failure summaryFailure = Failure.NONE, noteFailure = Failure.NONE, updateFailure = Failure.NONE;
        LookupPresence readback = LookupPresence.FOUND;
        CopyUpdateKind retraction = CopyUpdateKind.EDITED;
        CopyUpdateKind deletion = CopyUpdateKind.GONE;

        /** Whether the workspace now uses another account than the one that wrote the copies, which may edit none. */
        boolean otherAccount;

        boolean fallback;

        /** The provider that this fake stands in for. */
        IntegrationKind kind = IntegrationKind.GITHUB;

        /** Runs once, at the start of the next provider write, as a concurrent action during the call. */
        @Nullable
        Runnable duringWrite;

        @Nullable
        String lastSummaryLookupMarker;

        final Map<UUID, String> references = new HashMap<>();
        final Map<UUID, String> physical = new HashMap<>();
        final Map<UUID, String> markers = new HashMap<>();

        @Override
        public IntegrationKind kind() {
            return kind;
        }

        @Override
        public LiveHead liveHead(CommentTarget target) {
            return LiveHead.CURRENT;
        }

        private void during() {
            var hook = duringWrite;
            duringWrite = null;
            if (hook != null) hook.run();
        }

        private void committed(UUID id) {
            assertThat(copies.findById(id).orElseThrow().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copies.findById(id).orElseThrow().getWriteStartedAt()).isNotNull();
        }

        private SummaryReceipt postSummary(SummaryComment content) {
            during();
            committed(content.copyId());
            summaryCreates++;
            if (summaryFailure == Failure.BEFORE_CREATE)
                throw new IllegalStateException("Provider request was not received.");
            physical.put(content.copyId(), content.body());
            if (content.writeMarker() != null) markers.put(content.copyId(), content.writeMarker());
            if (summaryFailure == Failure.AFTER_CREATE) throw new IllegalStateException("Provider response was lost.");
            return new SummaryReceipt(
                    references.getOrDefault(content.copyId(), content.copyId().toString()),
                    "https://example.test/comments/" + content.copyId());
        }

        @Override
        public CopyUpdateReceipt updateSummary(CommentTarget target, SummaryReceipt existing, SummaryComment content) {
            during();
            updates++;
            if (updateFailure == Failure.LIMITED) return CopyUpdateReceipt.limited(content.copyId());
            corrected.add(content.copyId());
            if (updateFailure == Failure.BEFORE_CREATE)
                throw new IllegalStateException("The quiet edit response was lost.");
            if (otherAccount) return CopyUpdateReceipt.writtenByAnotherAccount(content.copyId());
            UUID id = UUID.fromString(existing.externalRef());
            if (!physical.containsKey(id))
                return new CopyUpdateReceipt(
                        content.copyId(), CopyUpdateKind.GONE, existing.externalRef(), existing.url(), null);
            physical.put(id, content.body());
            if (content.writeMarker() != null) markers.put(id, content.writeMarker());
            if (updateFailure == Failure.AFTER_CREATE)
                throw new IllegalStateException("The quiet edit response was lost.");
            return new CopyUpdateReceipt(
                    content.copyId(), CopyUpdateKind.EDITED, existing.externalRef(), existing.url(), null);
        }

        /**
         * Writes the summary, then the notes, each behind its own fence, as an adapter may. Like an adapter it never
         * throws for a provider failure: a lost answer leaves the copy attempted, so only readback can settle it.
         */
        @Override
        public CopyWriteResult postPackage(CommentTarget target, CommentBatch publication, CopyWriteFence fence) {
            var receipts = new ArrayList<CopyReceipt>();
            var summary = publication.summary();
            if (summary != null) {
                if (!fence.beforeCreate(List.of(summary.copyId()), List.of())) return CopyWriteResult.of(List.of());
                try {
                    var handle = postSummary(summary);
                    receipts.add(new CopyReceipt(
                            summary.copyId(), CopyDisposition.POSTED, handle.externalRef(), handle.url(), true, null));
                } catch (IllegalStateException unknown) {
                    receipts.add(CopyReceipt.attempted(summary.copyId()));
                }
            }
            var notes = publication.notes();
            if (notes.isEmpty()) return CopyWriteResult.of(receipts);
            if (!fence.beforeCreate(notes.stream().map(InlineComment::copyId).toList(), List.copyOf(receipts)))
                return CopyWriteResult.of(receipts);
            for (var note : notes) {
                committed(note.copyId());
                noteCreates++;
                if (noteFailure == Failure.BEFORE_CREATE || noteFailure == Failure.AFTER_CREATE) {
                    if (noteFailure == Failure.AFTER_CREATE) physical.put(note.copyId(), note.body());
                    receipts.add(CopyReceipt.attempted(note.copyId()));
                    continue;
                }
                physical.put(note.copyId(), note.body());
                markers.put(note.copyId(), note.writeMarker());
                receipts.add(receipt(note.copyId()));
            }
            return CopyWriteResult.of(receipts);
        }

        private CopyReceipt receipt(UUID id) {
            return new CopyReceipt(
                    id,
                    CopyDisposition.POSTED,
                    references.getOrDefault(id, id.toString()),
                    "https://example.test/notes/" + id,
                    true,
                    fallback ? CopyForm.FILE_NOTE : CopyForm.LINE_NOTE);
        }

        @Override
        public @Nullable List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication) {
            var notes = publication.notes();
            if (this.readback == LookupPresence.UNKNOWN) return null;
            var found = new ArrayList<CopyReceipt>();
            var summary = publication.summary();
            if (summary != null) {
                lastSummaryLookupMarker = summary.writeMarker();
                if (physical.containsKey(summary.copyId()))
                    found.add(new CopyReceipt(
                            summary.copyId(),
                            CopyDisposition.PRESERVED_EXISTING,
                            references.getOrDefault(
                                    summary.copyId(), summary.copyId().toString()),
                            "https://example.test/comments/" + summary.copyId(),
                            true,
                            null));
            }
            notes.stream()
                    .filter(note -> physical.containsKey(note.copyId()))
                    .map(note -> receipt(note.copyId()))
                    .forEach(found::add);
            return found;
        }

        @Override
        public List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> receipts) {
            during();
            return receipts.stream()
                    .map(receipt -> {
                        if (otherAccount) return CopyUpdateReceipt.writtenByAnotherAccount(receipt.copyId());
                        deleted.add(receipt.copyId());
                        if (deletion == CopyUpdateKind.GONE)
                            physical.keySet()
                                    .removeIf(id -> references
                                            .getOrDefault(id, id.toString())
                                            .equals(receipt.externalRef()));
                        return new CopyUpdateReceipt(
                                receipt.copyId(), deletion, receipt.externalRef(), receipt.externalUrl(), null);
                    })
                    .toList();
        }

        @Override
        public List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> receipts) {
            during();
            return receipts.stream()
                    .map(receipt -> {
                        if (otherAccount) return CopyUpdateReceipt.writtenByAnotherAccount(receipt.copyId());
                        retracted.add(receipt.copyId());
                        corrected.add(receipt.copyId());
                        if (retraction == CopyUpdateKind.GONE) physical.remove(receipt.copyId());
                        if (retraction == CopyUpdateKind.EDITED)
                            physical.computeIfPresent(receipt.copyId(), (id, body) -> "This feedback was withdrawn.");
                        return new CopyUpdateReceipt(
                                receipt.copyId(), retraction, receipt.externalRef(), receipt.externalUrl(), null);
                    })
                    .toList();
        }
    }
}
