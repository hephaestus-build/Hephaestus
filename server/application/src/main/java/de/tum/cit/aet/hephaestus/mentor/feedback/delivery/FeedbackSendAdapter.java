package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.action.ToolActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Sends one feedback to its work. One service carries out every operation. Each copy carries a marker, so an attempt
 * whose write may have reached the provider reads the copy back first.
 */
@Component
@ConditionalOnServerRole
public record FeedbackSendAdapter(
        FeedbackSendService sender,
        FeedbackSendTransactions transactions,
        FeedbackRepository feedback,
        ActiveConnections sources,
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

    /** The key of an action names its operation, and the service decodes it by name. */
    @Override
    public ActionVariants variants() {
        return ActionVariants.keySuffix(List.of(FeedbackSendAction.values()));
    }

    /** Every write passes its own check to the fence, which reads the feedback and its copies under their locks. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    /**
     * A withdrawn copy is removed after the resume. New text is withheld. A send that writes no copy only reads back an
     * earlier write, which an erasure waits for.
     */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        if (FeedbackSendQueue.actionOf(idempotencyKey) == FeedbackSendAction.RETRACT) return InactiveWorkspace.WAITS;
        return payload.hasNonNull(FeedbackSendQueue.COPY_LANE)
                ? InactiveWorkspace.WITHHELD
                : InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        return sources.providerSuspended(Objects.requireNonNull(workspaceId));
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
