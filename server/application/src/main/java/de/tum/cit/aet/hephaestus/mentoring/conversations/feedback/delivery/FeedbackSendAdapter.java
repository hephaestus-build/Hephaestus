package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionCheck;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionEnded;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRef;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.CheckResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.context.actions.outbox.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ToolActionAdapter;
import de.tum.cit.aet.hephaestus.context.actions.outbox.Wanted;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Takes back the comments that an earlier release posted for one feedback, and reads back a comment whose write lost its
 * answer. It posts no comment.
 */
@Component
@ConditionalOnServerRole
public record FeedbackSendAdapter(
        FeedbackSendService sender,
        FeedbackSendTransactions transactions,
        FeedbackRepository feedback,
        ProductItemQuery items,
        FeedbackRestoreCheck restore)
        implements ToolActionAdapter, RestoreFollowUp {
    /**
     * The comments of one feedback on the reviewed work. {@link FeedbackSendAction} says what the action does. Each
     * comment carries a marker, so an attempt whose write may have started reads back first. A removal wants {@link
     * Wanted#PRESENT}, the change made, because the adapter decides at the attempt which of the two it is.
     */
    public static final ActionKind KIND =
            ActionKind.readBack("WORK_COMMENT", "work", RestoreScopeRule.TARGET).withOperation();

    @Override
    public ActionKind kind() {
        return KIND;
    }

    /** Each removal passes its own check to the fence, which reads the feedback and its copies under their locks. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    /** Each send reads the switches itself before the fence, and a removal obeys none. */
    @Override
    public @Nullable ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return null;
    }

    /**
     * A withdrawn copy is removed after the resume. Any other send only reads back an earlier write, which an erasure
     * waits for.
     */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return FeedbackSendQueue.actionOf(idempotencyKey) == FeedbackSendAction.RETRACT
                ? InactiveWorkspace.WAITS
                : InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        long workspace = Objects.requireNonNull(workspaceId);
        var id = UUID.fromString(payload.required("feedbackId").asString());
        return feedback.findByIdAndWorkspaceId(id, workspace)
                .map(Feedback::getReviewedItemId)
                .flatMap(item -> items.findAlsoRemoved(workspace, item))
                .filter(items::toolPaused)
                .isPresent();
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        return sender.send(attempt);
    }

    @Override
    public CheckResult check(ActionCheck check) {
        return restore.check(check);
    }

    @Override
    public void apply(ActionCheck check, Data data) {
        restore.apply(check, data);
    }

    /** The feedback of the send, and the feedback that it edits. */
    @Override
    public void holdOwner(ActionRef action) {
        feedback.lockCorrectionFamily(
                Objects.requireNonNull(action.workspaceId()), FeedbackSendQueue.feedbackOf(action.idempotencyKey()));
        transactions.holdCopies(
                Objects.requireNonNull(action.workspaceId()), FeedbackSendQueue.feedbackOf(action.idempotencyKey()));
    }

    @Override
    public void ended(ActionEnded ended) {
        long workspaceId = Objects.requireNonNull(ended.workspaceId());
        var feedbackId = FeedbackSendQueue.feedbackOf(ended.idempotencyKey());
        transactions.ended(workspaceId, feedbackId, ended.state(), ended.reason(), ended.foundDuringRestore());
    }
}
