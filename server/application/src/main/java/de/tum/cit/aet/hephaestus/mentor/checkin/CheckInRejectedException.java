package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import java.io.Serial;

/** A check-in change that its current state refuses. Nothing was written. */
public final class CheckInRejectedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** The person saw an earlier revision. */
        STALE_REVISION,
        /** A stopped check-in is final. */
        STOPPED,
        /** The check-in should follow up the goal, and the account keeps none. */
        NO_GOAL;

        public LabelDTO label() {
            return MentoringCopy.label(MentoringCopy.code("check-in.rejected.", this));
        }
    }

    private final Reason reason;

    public CheckInRejectedException(Reason reason) {
        super(reason.label().text());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
