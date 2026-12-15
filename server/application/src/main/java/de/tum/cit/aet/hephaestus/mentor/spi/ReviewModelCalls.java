package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import java.util.UUID;

/**
 * The model call of a sealed review's mentor attempt: one request on the attempt's frozen route, through the model
 * gateway's budget, capacity, ledger and dispatch fence, billed to the attempt. The caller holds no transaction.
 */
public interface ReviewModelCalls {
    /** Asks the model to answer {@code prompt} with its one tool. */
    Answer ask(Call call);

    /**
     * One call.
     *
     * @param deadline when the call must end: the attempt's lease
     */
    record Call(
            UUID attemptId,
            long leaseEpoch,
            Instant deadline,
            ReviewScope scope,
            FrozenRoute route,
            SealedReviewRef review,
            Prompt prompt) {}

    /** What the gateway sends: the system and input text and the one tool that the model may call. */
    interface Prompt {
        String system();

        String input();

        String toolName();

        String toolDescription();

        /** The tool's JSON schema. */
        String toolParameters();
    }

    /** What the model answered. */
    sealed interface Answer {
        /**
         * The model called the tool with {@code arguments}, a JSON object.
         *
         * @param model the model that answered, as its provider names it, for the provenance of the words
         */
        record Called(String arguments, String model) implements Answer {}

        /** The model answered without calling the tool. */
        record NoCall() implements Answer {}

        /**
         * The gateway refused the call, or the provider failed, for {@code reason}.
         *
         * @param ended the attempt may no longer call: its lease, route or authority is gone
         */
        record Refused(String reason, boolean ended) implements Answer {}
    }
}
