package de.tum.cit.aet.hephaestus.agentruns.run.call;

import java.io.Serial;
import org.jspecify.annotations.Nullable;

/** Holds an attempt's calls to the work that its owner plans for it, whatever its runner asks. */
public interface AttemptCallLimits extends CallOwner {
    void check(CallAttempt attempt);

    enum Reason {
        /** The review cannot be used in this workspace. */
        BUDGET,
        /** The attempt reached its limit for model calls. */
        WORK_SPENT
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
