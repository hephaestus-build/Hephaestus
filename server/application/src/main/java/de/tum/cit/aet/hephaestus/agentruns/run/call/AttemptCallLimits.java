package de.tum.cit.aet.hephaestus.agentruns.run.call;

import java.io.Serial;
import java.math.BigDecimal;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Holds an attempt's calls to the work that its owner plans for it, whatever its runner asks. */
public interface AttemptCallLimits extends CallOwner {
    /**
     * Admits the call to the attempt's work. It may wait for an earlier call of the attempt, at most until the call's
     * work deadline.
     *
     * @return what the call holds until it ends
     * @throws Refused when the attempt's work has no room for the call
     */
    Hold hold(CallAttempt attempt, Call call);

    /**
     * The call that asks for room.
     *
     * @param bytes the bytes of its request
     * @param practiceId the practice that the caller names for it, or null when it names none
     * @param cost the most that it can cost
     */
    record Call(int bytes, Instant workDeadline, @Nullable Long practiceId, CostBound cost) {}

    /** The most that a call can cost at the model and price that an attempt froze. */
    @FunctionalInterface
    interface CostBound {
        /** @throws Refused when nothing bounds the cost of the call's request */
        BigDecimal at(JsonNode admission);
    }

    /** What a call holds while it runs. */
    @FunctionalInterface
    interface Hold extends AutoCloseable {
        Hold NONE = () -> {};

        @Override
        void close();
    }

    enum Reason {
        /** The work's own budget, or the bounds that its model froze, have no room for the call. */
        BUDGET,
        /** The attempt made the most calls, or used the most tokens, that its work may take. */
        WORK_SPENT,
        /** The work deadline passed while the call waited. */
        WORK_TIME,
        /** The practice that the call names has no model in its frozen method. */
        NO_MODEL
    }

    /** The attempt's work has no room for the call. */
    final class Refused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Reason reason;

        public Refused(Reason reason) {
            this(reason, null);
        }

        public Refused(Reason reason, @Nullable Throwable cause) {
            super("The attempt's work has no room for the model call: " + reason, cause);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
}
