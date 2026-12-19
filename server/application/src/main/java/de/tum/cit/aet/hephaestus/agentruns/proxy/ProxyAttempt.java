package de.tum.cit.aet.hephaestus.agentruns.proxy;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptJwt;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The attempt whose model calls the gateway routes and bills: a review job's or a Hephaestus turn's. An attempt token names
 * it, and so does a sandbox's run through its kind ({@code SandboxRunKind#attempt}). The attempt's row holds everything
 * else, so a caller cannot claim more.
 *
 * @param id the {@code review_job} id, or the {@code conversation_turn} id
 * @param epoch the claim of the run that the attempt holds ({@code lease_epoch})
 * @param runId the attempt's run: a review job's, or a turn's
 * @param workDeadline when a review attempt's work ends; null for a turn
 */
public record ProxyAttempt(
        Caller caller,
        UUID id,
        long workspaceId,
        int epoch,
        UUID runId,
        @Nullable Instant workDeadline,
        @Nullable Integer draftGeneration) {
    /**
     * The body of the {@code 409} for an attempt that no longer runs. No provider sends it, so a runner that reads it
     * knows its attempt ended rather than that a provider refused a call; {@code pi-model-failure.ts} holds the same.
     */
    public static final String ATTEMPT_ENDED = "This attempt no longer holds its lease.";

    public ProxyAttempt(
            Caller caller, UUID id, long workspaceId, int epoch, UUID runId, @Nullable Instant workDeadline) {
        this(caller, id, workspaceId, epoch, runId, workDeadline, null);
    }

    /** Whose attempt it is. */
    public enum Caller {
        REVIEW,
        TURN,
        DRAFT_REPORT
    }

    public static ProxyAttempt of(AttemptJwt token) {
        return new ProxyAttempt(
                switch (token.kind()) {
                    case REVIEW -> Caller.REVIEW;
                    case TURN -> Caller.TURN;
                },
                token.id(),
                token.workspaceId(),
                token.epoch(),
                token.runId(),
                token.workDeadline());
    }
}
