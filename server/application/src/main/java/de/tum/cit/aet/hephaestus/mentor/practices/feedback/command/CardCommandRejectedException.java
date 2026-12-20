package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import java.io.Serial;

/** A command that the card refused before it took effect. Nothing was written. */
public final class CardCommandRejectedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** The card changed since the person saw the preview. */
        STALE_REVISION("card-command.rejected.stale-revision"),
        /** The command does not apply now, also while another command is pending. */
        NOT_ALLOWED_NOW("card-command.rejected.not-allowed-now"),
        /** The command arrives with the composer (MB-5006). */
        NOT_YET_AVAILABLE("card-command.rejected.not-yet-available"),
        /** The operation ID belongs to another command. */
        OPERATION_ID_REUSED("card-command.rejected.operation-id-reused"),
        /** The person's data was erased, so nothing more is written for them. */
        PERSON_ERASED("card-command.person-erased");

        private final String code;

        Reason(String code) {
            this.code = code;
        }

        public LabelDTO label() {
            return MentoringCopy.label(code);
        }
    }

    private final Reason reason;

    public CardCommandRejectedException(Reason reason) {
        super(reason.label().text());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
