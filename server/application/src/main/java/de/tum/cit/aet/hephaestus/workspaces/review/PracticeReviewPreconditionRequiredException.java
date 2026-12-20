package de.tum.cit.aet.hephaestus.workspaces.review;

import java.io.Serial;

public class PracticeReviewPreconditionRequiredException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PracticeReviewPreconditionRequiredException() {
        super("The If-Match header must contain the current ETag of the practice review settings.");
    }
}
