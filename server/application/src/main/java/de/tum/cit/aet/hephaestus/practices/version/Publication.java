package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** Whether a version may be published, and what that does to the meaning of its results. */
public final class Publication {
    static final int MAX_REASON = 1000;

    private Publication() {}

    /** The answer to "Is the expectation the same?". */
    @Schema(name = "PracticeExpectation")
    public enum Expectation {
        SAME,
        NEW
    }

    /** Whether a trial of the same check gave an answer before the publication. */
    @Schema(name = "PracticeTestState")
    public enum TestState {
        /** The check comes from the catalog unchanged, or the version changed nothing that Hephaestus checks. */
        NOT_NEEDED,
        NOT_TESTED,
        TESTED
    }

    public enum Refusal {
        /** The version is the same as the one that it is compared with. */
        NOTHING_CHANGED,
        EXPECTATION_MISSING,
        REASON_MISSING,
        /** The reason is too long, or the database cannot store a character of it. */
        REASON_INVALID,
        /** No trial of this check gave an answer, and the admin did not confirm that. */
        NOT_TESTED
    }

    public enum Meaning {
        /** Results of the compared version and of this one count together. */
        KEPT,
        /** It means the same as the last version in use with the same check, and else something of its own. */
        BY_DIGEST,
        /** Earlier results keep their own meaning. */
        NEW
    }

    /** @param change null for the first version of a practice, which is compared with nothing */
    public record Request(
            @Nullable PracticeChange change,
            PracticeTrialState tried,
            boolean confirmNotTested,
            @Nullable Expectation expectation,
            @Nullable String reason) {}

    /** What {@link PracticePublications#publish} records. {@code expectation} and {@code reason} count for a changed check. */
    public record Outcome(
            @Nullable PracticeChange change,
            TestState testState,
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
            if (request.reason().strip().length() > MAX_REASON || !WorkflowFiles.storable(request.reason()))
                return Refusal.REASON_INVALID;
        }
        return request.tried() == PracticeTrialState.ANSWERED || request.confirmNotTested() ? null : Refusal.NOT_TESTED;
    }

    /** What the publication says about the test of a version that {@link #refusal} lets through. */
    public static TestState testState(Request request) {
        var change = request.change();
        if (change != null && change != PracticeChange.CHECK) return TestState.NOT_NEEDED;
        return testState(request.tried());
    }

    public static TestState testState(PracticeTrialState tried) {
        return tried == PracticeTrialState.ANSWERED ? TestState.TESTED : TestState.NOT_TESTED;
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
