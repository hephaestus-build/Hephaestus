package de.tum.cit.aet.hephaestus.workspaces.practices.review;

import java.io.Serial;

public class StalePracticeReviewSettingsException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public StalePracticeReviewSettingsException() {
        super("The practice review settings changed after you loaded them. Reload and try again.");
    }
}
