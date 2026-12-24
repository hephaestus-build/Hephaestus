package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRestoreCheck;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandSettlement;
import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Sends one feedback to its work ({@link FeedbackSendAdapterConfiguration}). One service carries out every kind of send. Each
 * copy carries a marker, so an attempt whose write may have reached the provider reads the copy back first.
 */
public record FeedbackSendAdapter(
        ActionKind kind,
        FeedbackSendService sender,
        FeedbackSendTransactions transactions,
        CardCommandSettlement commands,
        @Nullable FeedbackRestoreCheck restore)
        implements ActionAdapter, RestoreFollowUp {

    /** The send actions of this kind: the key of an action names its send, and the service decodes it by name. */
    @Override
    public ActionVariants variants() {
        return ActionVariants.keySuffix(Arrays.stream(FeedbackSendAction.values())
                .filter(action -> FeedbackSendQueue.kindOf(action) == kind)
                .toList());
    }

    /** Every write passes its own check to the fence, which reads the feedback and its copies under their locks. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        return sender.send(attempt);
    }

    @Override
    public CheckResult check(ActionCheck check) {
        var reader = restore;
        return reader == null ? ActionAdapter.super.check(check) : reader.check(check);
    }

    @Override
    public void apply(ActionCheck check, Data data) {
        Objects.requireNonNull(restore).apply(check, data);
    }

    @Override
    public void ended(ActionEnded ended) {
        long workspaceId = Objects.requireNonNull(ended.workspaceId());
        var feedbackId = FeedbackSendQueue.feedbackOf(ended.idempotencyKey());
        transactions.ended(workspaceId, feedbackId, ended.state(), ended.reason(), ended.foundDuringRestore());
        // A person's command on the copy settles from what the send left (CARD-COMMANDS § 4.3).
        commands.ended(workspaceId, feedbackId, ended.reason());
    }
}
