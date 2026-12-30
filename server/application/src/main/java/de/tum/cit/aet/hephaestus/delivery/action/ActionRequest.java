package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One effect to enqueue.
 *
 * @param workspaceId the workspace the effect belongs to; NULL only for an {@link ActionKind#instanceLevel()} kind
 * @param laneKey actions with the same key run one at a time, in enqueue order, such as every write to one comment
 * @param idempotencyKey the natural key of the effect; enqueuing it again returns the existing action
 * @param deliveryKey the stable key recorded by a provider that supports readback
 * @param payload everything the adapter needs, frozen now; email notices resolve names and addresses at send time, and
 *     any other personal data in it belongs to {@code subjectAccountId} or {@code nativeRecipient}
 * @param subjectAccountId the account the effect addresses, so its erasure cancels the action
 * @param maxAttempts the attempts before the action ends {@link ActionStopReason#ATTEMPTS_EXHAUSTED}
 * @param expiresAt when an action that has not started is no longer worth sending; the first write clears it, and a
 *     removal keeps it
 * @param nativeRecipient the addressed provider identity, retained for native-identity erasure
 * @param restoreScope the scope declared by the kind, used by all admission paths
 * @param wanted whether the effect puts something at the provider or removes it
 * @param operation what a {@link ActionKind#WORK_COMMENT} does; NULL for every other kind
 */
public record ActionRequest(
        ActionKind kind,
        @Nullable Long workspaceId,
        String laneKey,
        String idempotencyKey,
        String deliveryKey,
        JsonNode payload,
        @Nullable Long subjectAccountId,
        int maxAttempts,
        @Nullable Instant expiresAt,
        @Nullable PersonIdentity nativeRecipient,
        RestoreScope restoreScope,
        Wanted wanted,
        @Nullable FeedbackSendAction operation) {

    /** An effect that shall be there. {@link #removing} gives the one that takes it away. */
    public ActionRequest(
            ActionKind kind,
            @Nullable Long workspaceId,
            String laneKey,
            String idempotencyKey,
            String deliveryKey,
            JsonNode payload,
            @Nullable Long subjectAccountId,
            int maxAttempts,
            @Nullable Instant expiresAt,
            @Nullable PersonIdentity nativeRecipient,
            RestoreScope restoreScope) {
        this(
                kind,
                workspaceId,
                laneKey,
                idempotencyKey,
                deliveryKey,
                payload,
                subjectAccountId,
                maxAttempts,
                expiresAt,
                nativeRecipient,
                restoreScope,
                Wanted.PRESENT,
                null);
    }

    public ActionRequest {
        if (workspaceId == null && !kind.instanceLevel())
            throw new IllegalArgumentException(kind + " actions belong to a workspace");
        if (laneKey.isBlank() || laneKey.length() > 255 || idempotencyKey.isBlank() || idempotencyKey.length() > 255)
            throw new IllegalArgumentException("Lane and idempotency keys are 1 to 255 characters");
        if (deliveryKey.isBlank()) throw new IllegalArgumentException("An action needs a delivery key");
        if (wanted == Wanted.NOT_SENT) throw new IllegalArgumentException("A request wants something at the provider");
        if (maxAttempts < 1) throw new IllegalArgumentException("An action needs at least one attempt");
        if ((kind == ActionKind.WORK_COMMENT) != (operation != null))
            throw new IllegalArgumentException("Exactly a comment on the work has an operation");
        if (operation == FeedbackSendAction.EDIT || operation == FeedbackSendAction.READBACK)
            throw new IllegalArgumentException("The comment operation has been retired");
        var scopeRule = kind.restoreScopeRule(wanted, operation);
        if (!scopeRule.accepts(restoreScope))
            throw new IllegalArgumentException(kind + " actions require restore scope " + scopeRule);
    }

    /** The same request for an effect that removes what Hephaestus wrote, of a kind that also writes. */
    public ActionRequest removing() {
        return new ActionRequest(
                kind,
                workspaceId,
                laneKey,
                idempotencyKey,
                deliveryKey,
                payload,
                subjectAccountId,
                maxAttempts,
                expiresAt,
                nativeRecipient,
                restoreScope,
                Wanted.GONE,
                operation);
    }

    @Nullable
    Instant restoreTime() {
        return switch (restoreScope) {
            case RestoreScope.SourceTime source -> source.instant();
            case RestoreScope.Target target -> target.targetCreatedAt();
            case RestoreScope.NotNeeded notNeeded -> null;
        };
    }

    @Nullable
    String restoreTarget() {
        return restoreScope instanceof RestoreScope.Target target ? target.providerTarget() : null;
    }

    /** Enqueues an effect whose delivery identity is its existing idempotency key. */
    public static ActionRequest keyedByIdempotency(
            ActionKind kind,
            @Nullable Long workspaceId,
            String laneKey,
            String idempotencyKey,
            JsonNode payload,
            Options options) {
        String prefix = switch (kind) {
            case REVIEW_COMMAND_REPLY -> "reply";
            case EMAIL -> "email";
            case WORK_COMMENT -> options.operation() == FeedbackSendAction.RETRACT ? "retract" : "work";
            case SLACK_POST -> "slack";
            case SLACK_NOTICE -> "notify";
            case FILE_ISSUE, WORK_THREAD -> "task";
            case SLACK_JOIN, SLACK_CONSENT -> "channel";
        };
        return new ActionRequest(
                kind,
                workspaceId,
                laneKey,
                idempotencyKey,
                DeliveryKeys.fromIdempotencyKey(prefix, workspaceId, idempotencyKey),
                payload,
                options.subjectAccountId(),
                options.maxAttempts(),
                options.expiresAt(),
                options.nativeRecipient(),
                options.restoreScope(),
                Wanted.PRESENT,
                options.operation());
    }

    public record Options(
            @Nullable Long subjectAccountId,
            int maxAttempts,
            @Nullable Instant expiresAt,
            @Nullable PersonIdentity nativeRecipient,
            RestoreScope restoreScope,
            @Nullable FeedbackSendAction operation) {

        /** The options of an action that is no comment on the work. */
        public Options(
                @Nullable Long subjectAccountId,
                int maxAttempts,
                @Nullable Instant expiresAt,
                @Nullable PersonIdentity nativeRecipient,
                RestoreScope restoreScope) {
            this(subjectAccountId, maxAttempts, expiresAt, nativeRecipient, restoreScope, null);
        }
    }
}
