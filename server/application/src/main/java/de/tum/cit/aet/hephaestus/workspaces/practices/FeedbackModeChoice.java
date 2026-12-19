package de.tum.cit.aet.hephaestus.workspaces.practices;

import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import org.jspecify.annotations.Nullable;

/** The feedback modes an admin can choose. Approve first ended at the cutover (ADR 0121, amendment of 2026-12-06). */
public final class FeedbackModeChoice {
    private FeedbackModeChoice() {}

    public static void requireOffered(@Nullable FeedbackMode mode) {
        if (mode == FeedbackMode.APPROVE_FIRST) {
            throw new InvalidInputException("Approve first has ended. Choose Automatic, On request or Off.");
        }
    }
}
