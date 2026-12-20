package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import java.util.Locale;

/** Why a confirmed command did not take effect (CARD-COMMANDS § 5). */
public enum CardCommandRefusal {
    /** Its send reached its attempt limit, or ended without the effect. */
    ATTEMPT_LIMIT,
    /** Its send did not start by its deadline. */
    DEADLINE,
    /** The work merged, closed or moved to a new version before the write. */
    WORK_MOVED_ON,
    /** A restore undid the withdrawal, so the copy stays on the work. */
    RESTORED;

    /** The open code on the wire; its label code is {@code card-command.refused.<code>}. */
    public String code() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
