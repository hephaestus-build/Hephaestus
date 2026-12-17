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
     * @param lean the call asks the model for no reasoning, so that its output limit goes to the answer: the call after an
     *     answer that the limit {@link Answer.Cut cut}. A model with no reasoning effort set has nothing to lower, so
     *     its lean call answers {@link Answer.Cut} without a call.
     */
    record Call(
            UUID attemptId,
            long leaseEpoch,
            Instant deadline,
            ReviewScope scope,
            FrozenRoute route,
            SealedReviewRef review,
            Prompt prompt,
            boolean lean) {}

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
         * The provider stopped the answer at the call's output limit, so any tool call in it is incomplete. A reasoning
         * model can spend the whole limit on its reasoning, so the same call can be cut again.
         */
        record Cut() implements Answer {}

        /**
         * The gateway refused the call, or the provider failed, for {@code reason}.
         *
         * @param ended the attempt may no longer call: its lease, route or authority is gone
         */
        record Refused(String reason, boolean ended) implements Answer {}
    }
}
