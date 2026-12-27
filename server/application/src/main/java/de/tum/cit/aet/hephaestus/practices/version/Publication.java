package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import org.jspecify.annotations.Nullable;

/** Whether a version may be published, and what that does to the meaning of its results. */
public final class Publication {
    private Publication() {}

    /** The answer to "Is the expectation the same?". An unclear one counts as new. */
    public enum Expectation {
        SAME,
        NEW,
        UNCLEAR
    }

    public enum Refusal {
        /** The version is the same as the one that it is compared with. */
        NOTHING_CHANGED,
        EXPECTATION_MISSING,
        REASON_MISSING,
        /** No trial of this check gave an answer. Publishing without a test is a choice of its own. */
        NOT_TESTED,
        /** Publishing without a test is only for a check that no trial answered. */
        ALREADY_TESTED
    }

    public enum Meaning {
        /** Results of the compared version and of this one count together. */
        KEPT,
        /** The versions of the practice with the same review digest share their meaning. */
        BY_DIGEST,
        /** Earlier results keep their own meaning. */
        NEW
    }

    /** @param change null for the first version of a practice, which is compared with nothing */
    public record Request(
            @Nullable PracticeChange change,
            PracticeTrialState tried,
            boolean withoutTesting,
            @Nullable Expectation expectation,
            @Nullable String reason) {}

    /** Why the version cannot be published; null when it can. */
    public static @Nullable Refusal refusal(Request request) {
        var change = request.change();
        if (change == PracticeChange.NONE) return Refusal.NOTHING_CHANGED;
        if (change != null && change != PracticeChange.CHECK) return null;
        if (change != null) {
            if (request.expectation() == null) return Refusal.EXPECTATION_MISSING;
            if (request.reason() == null || request.reason().isBlank()) return Refusal.REASON_MISSING;
        }
        boolean tested = request.tried() == PracticeTrialState.ANSWERED;
        if (tested == request.withoutTesting()) return tested ? Refusal.ALREADY_TESTED : Refusal.NOT_TESTED;
        return null;
    }

    /** The meaning of a version that {@link #refusal} lets through. */
    public static Meaning meaning(@Nullable PracticeChange change, @Nullable Expectation expectation) {
        if (change == null) return Meaning.NEW;
        return switch (change) {
            case NONE, BESIDE_THE_CHECK -> Meaning.KEPT;
            case REVIEWER -> Meaning.BY_DIGEST;
            case CHECK -> expectation == Expectation.SAME ? Meaning.KEPT : Meaning.NEW;
        };
    }
}
