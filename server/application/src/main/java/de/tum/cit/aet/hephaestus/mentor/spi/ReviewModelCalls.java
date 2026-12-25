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
            boolean lean) {
        /** The same call with the model's least reasoning, after the output limit cut the first answer. */
        public Call asLean() {
            return new Call(attemptId, leaseEpoch, deadline, scope, route, review, prompt, true);
        }

        /** The same call with {@code correction} in place of its prompt. A lean call stays lean. */
        public Call asking(Prompt correction) {
            return new Call(attemptId, leaseEpoch, deadline, scope, route, review, correction, lean);
        }
    }

    /** What the gateway sends: the system and input text and the one tool that the model may call. */
    interface Prompt {
        /** Which session of the review this is: the dispatch fence rechecks what that session read. */
        Session session();

        String system();

        String input();

        String toolName();

        String toolDescription();

        /** The tool's JSON schema. */
        String toolParameters();
    }

    /** The sessions of a sealed review, each a call of its own. */
    enum Session {
        /** The feedback on the work, over the review's work-place handoff ({@link WorkPlaceCompositions}). */
        WORK_PLACE,
        /** The person's practice page, over their own results ({@link PracticePageCompositions}). */
        PRACTICE_PAGE,
        /** A project team's call, over the team's packet ({@link TeamReviewPrompt}). */
        TEAM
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
