package de.tum.cit.aet.hephaestus.agentruns.run.model;

import java.time.Instant;
import java.util.UUID;

/**
 * A model call that the server makes itself for a mentor attempt, which has no sandbox: one request in process and
 * without a stream, through the model gateway's budget, capacity and ledger. The caller holds no transaction. Only a
 * server that runs the agent runtime has it, so personal admission reads its absence as a personal model that is not
 * set up.
 */
public interface RunModelCalls {
    /** Asks the model to answer {@code prompt} with its one tool, inside the attempt's dispatch fence. */
    Answer ask(Call call);

    /**
     * One call.
     *
     * @param reviewId the sealed review that the attempt answers, for the call's log lines
     * @param deadline when the call must end: the attempt's lease
     * @param route the attempt's route as it stands now; a route that names another model by then is not called
     * @param part the part of the attempt's work that the call sends, whose read the attempt's fence checks again
     * @param lean the call asks the model for no reasoning, so that its output limit goes to the answer. A model with no
     *     reasoning effort to lower answers {@link Answer.Cut} without a call
     */
    record Call(
            UUID attemptId,
            long leaseEpoch,
            UUID reviewId,
            Instant deadline,
            ModelRoute route,
            Prompt prompt,
            String part,
            boolean lean) {}

    /**
     * What the gateway sends: the system and input text and the one tool that the model may call.
     *
     * @param toolParameters the tool's JSON schema
     */
    record Prompt(String system, String input, String toolName, String toolDescription, String toolParameters) {}

    /** What the model answered. */
    sealed interface Answer {
        /**
         * The model called the tool with {@code arguments}, a JSON object.
         *
         * @param model the model that answered, as its provider names it
         */
        record Called(String arguments, String model) implements Answer {}

        /** The model answered without calling the tool. */
        record NoCall() implements Answer {}

        /** The provider stopped the answer at the call's output limit, so any tool call in it is incomplete. */
        record Cut() implements Answer {}

        /**
         * The gateway refused the call, or the provider failed, for {@code reason}.
         *
         * @param ended a later claim of the attempt would meet the same refusal
         */
        record Refused(String reason, boolean ended) implements Answer {}
    }
}
