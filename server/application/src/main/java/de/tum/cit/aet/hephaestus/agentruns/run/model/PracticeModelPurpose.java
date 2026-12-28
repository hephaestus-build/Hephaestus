package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import java.util.Arrays;
import java.util.Optional;

/** The model purposes that a practice can name. A name that is not here blocks the practice that names it. */
public enum PracticeModelPurpose {
    /** The model of the agent that reviews the work with the practice. */
    REVIEW_AGENT("review-agent", "review", ModelKind.CHAT);

    private final String purpose;
    private final String slot;
    private final ModelKind kind;

    PracticeModelPurpose(String purpose, String slot, ModelKind kind) {
        this.purpose = purpose;
        this.slot = slot;
        this.kind = kind;
    }

    public static Optional<PracticeModelPurpose> named(String name) {
        return Arrays.stream(values())
                .filter(known -> known.purpose.equals(name))
                .findFirst();
    }

    /** The name that a practice uses. */
    public String purpose() {
        return purpose;
    }

    /** The slot under which a review method stores the model. Stored methods hold it, so it never changes. */
    public String slot() {
        return slot;
    }

    public ModelKind kind() {
        return kind;
    }
}
