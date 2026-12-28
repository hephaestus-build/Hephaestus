package de.tum.cit.aet.hephaestus.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What a trial's codes tell an admin's MCP client: which statuses are final, what each outcome means, and the next step
 * after a stop or withheld reason. The next step is derived from the reason, so it is no new trial output (ADR 0110,
 * update of 2026-12-17). The switches have no default: a new stop reason, outcome or candidate refusal does not
 * compile without its meaning.
 */
final class McpTrialCodes {

    /** A reason stored in lower case, such as a candidate refusal, goes out in upper case. */
    private static final Pattern LOWER_CODE = Pattern.compile("[a-z][a-z0-9_]{0,63}");

    /** What the admin can do after a reason. No step names a person or a person's choice. */
    enum Step {
        TRY_AGAIN("The trial ended without a result. This says nothing about the work. Start the trial again. If this"
                + " occurs again, read get_review_health"),
        FIX_WORKFLOW("The practice's workflow has a fault. It did not start, threw an error, ended without a result or"
                + " asked for a step that Hephaestus refused. This says nothing about the work. The same version can end"
                + " the same way again. Correct the workflow and try the new version"),
        CANCELLED("A person cancelled the trial, or Hephaestus stopped it. This says nothing about the work. Start a"
                + " new trial if you need one"),
        CHANGED("The review settings, the review model, the workspace's access or a source that the practice reads"
                + " changed before the trial ended. Or a newer review took the practice over. Start the trial again"),
        EVIDENCE("Hephaestus could not verify the sources, or the captured evidence was too little or too large. This"
                + " says nothing about the work. Try other work, or start the trial again after the work changes"),
        BUDGET("The workspace's AI budget ran out. Start the trial again when the budget allows it"),
        NOT_PERMITTED("Hephaestus may not review this work with this practice. This says nothing about the work. Try"
                + " other work"),
        TEAM_AI("No team AI rule lets a model read this team's work, so no model read it. This says nothing about the"
                + " work"),
        WORKSPACE_INACTIVE("The workspace is not active, so Hephaestus reviews no work in it. Start the trial again"
                + " when the workspace is active"),
        PRACTICE_STOPPED("An admin stopped the practice, so this review did not run it. A trial reviews a stopped"
                + " practice too, unless its version uses a script: start a new trial"),
        PRACTICES_DISABLED(
                "Practice reviews are off in the workspace, so the trial stopped. This says nothing about the"
                        + " work. Start the trial again when they are on"),
        WAIT_FOR_CHECKS(
                "The practice waits for the item's checks. Start the trial again when the checks have finished"),
        UNSUPPORTED_ITEM("The practice reads a source, or names a review event or role, that Hephaestus cannot use"
                + " for this kind of item. Change the practice, or try another kind of item"),
        UNKNOWN_MODEL_PURPOSE(
                "The practice names a model purpose that this version of Hephaestus does not know. This says"
                        + " nothing about the work. Change the practice"),
        VERSION_GONE("The submitted version that the trial read is no longer available, or its item was removed. Try"
                + " a version that is still available"),
        RESULT_REFUSED("The model's answer did not pass the checks of Hephaestus against the evidence, so no outcome"
                + " goes out. This says nothing about the work. Start the trial again. If this occurs again, check"
                + " the criteria and the sources that the practice reads"),
        WITHHELD("The result stays out of this answer. This says nothing about the work"),
        OTHER("Hephaestus has no next step for this reason");

        private final String text;

        Step(String text) {
            this.text = text;
        }
    }

    /** The step of each stop reason and candidate refusal, by the code that a membership stores. */
    private static final Map<String, Step> STORED_STEPS = storedSteps();

    private McpTrialCodes() {}

    static Step step(ReviewStopReason reason) {
        return switch (reason) {
            case TIMED_OUT,
                    EXECUTION_FAILED,
                    PREPARATION_FAILED,
                    PROCESSING_FAILED,
                    LEGACY_FAILURE,
                    EXECUTION_INCOMPLETE,
                    CALL_UNKNOWN,
                    SUSPECT_LISTING,
                    USAGE_UNVERIFIABLE,
                    DEADLINE,
                    ENUMERATION_FAILED,
                    ENUMERATION_LIMIT,
                    NO_SCAN_PRACTICES,
                    MODEL_UNAVAILABLE,
                    ERROR,
                    LEGACY_SCOPE_UNKNOWN,
                    NO_SANDBOX_ROOM,
                    COMPOSITION_UNCONFIRMED,
                    PROVIDER_UNAVAILABLE,
                    NOT_RUN -> Step.TRY_AGAIN;
            case WORKFLOW_FAILED -> Step.FIX_WORKFLOW;
            // A person's cancel and a runtime cancel both write CANCELLED. No code writes CANCELLED_BY_ADMIN as a stop.
            case ENGINE_CHANGED, CANCELLED, CANCELLED_BY_ADMIN -> Step.CANCELLED;
            case STALE_ROLLOUT_REVISION, REPLACED, MODEL_CHANGED, CONTRACT_CHANGED, SOURCES_MOVED, AUTHORITY_CHANGED ->
                Step.CHANGED;
            case LINKED_WORK_NOT_ACCESSIBLE, READINESS_REFUSED, EVIDENCE_TOO_LARGE, EVIDENCE_NOT_READ -> Step.EVIDENCE;
            case BUDGET -> Step.BUDGET;
            case PRACTICES_DISABLED -> Step.PRACTICES_DISABLED;
            case PERSON_DATA_ERASED -> Step.NOT_PERMITTED;
            case PERSON_ATTRIBUTION_UNKNOWN -> Step.NOT_PERMITTED;
            case TEAM_AI_NOT_PERMITTED -> Step.TEAM_AI;
            case RESULT_WITHHELD -> Step.WITHHELD;
        };
    }

    static Step step(CandidateRefusal refusal) {
        return switch (refusal) {
            case MALFORMED_CANDIDATE,
                    OUTCOME_PROBLEM_MISMATCH,
                    WARRANT_OUTCOME_MISMATCH,
                    RESULT_CITATIONS_REQUIRED,
                    MET_COVERAGE_INCOMPLETE,
                    COVERAGE_INCONSISTENT,
                    EXAMPLE_OUTCOME_MISMATCH,
                    EXAMPLE_OVERLAPS_PROBLEM,
                    BASIS_CITATION_OUT_OF_RANGE,
                    DUPLICATE_PROBLEM_KEY,
                    BASIS_STATE_UNSUPPORTED,
                    BASIS_REVISION_UNSUPPORTED,
                    QUOTE_UNVERIFIED,
                    SOURCE_UNAVAILABLE,
                    BASIS_WITNESS_MISSING,
                    DUTY_QUOTE_UNVERIFIED,
                    CONSULTED_SOURCE_UNREAD,
                    ABSENCE_NOT_SEARCHED,
                    ABSENCE_HITS_UNEXPLAINED,
                    ABSENCE_UNBOUNDED,
                    UNDECLARED_SOURCE_CITED,
                    UNFINISHED_RUN_CITED,
                    CITATION_ELEMENT_UNRESOLVED,
                    MET_ON_INCOMPLETE_CAPTURE,
                    PROBLEM_UNCONFIRMED -> Step.RESULT_REFUSED;
        };
    }

    /** The meaning of each outcome, from the evidence requirement in practice-feedback-language.mdx § Outcome. */
    static String meaning(ResultOutcome outcome) {
        return switch (outcome) {
            case MET -> "the evidence shows that the work meets the practice, with complete relevant coverage";
            case NOT_MET -> "the evidence shows at least one problem against the practice";
            case DOES_NOT_APPLY ->
                "a fact in the evidence excludes the practice from this work. This is a result, so do not start the"
                        + " trial again for it. If you expected the practice to apply, check its Applies when condition";
            case COULD_NOT_DETERMINE ->
                "the evidence cannot answer at least one question that matters. Check the criteria and the sources"
                        + " that the practice reads";
        };
    }

    /**
     * The reasons of {@link ReviewWithholdings} that are no stop reason. This list is a copy, so a test checks that every
     * constant of that class gets a step other than {@link Step#OTHER}.
     */
    private static Step withholding(String code) {
        return switch (code) {
            case ReviewWithholdings.ROLE_UNAVAILABLE,
                    ReviewWithholdings.ROLE_AMBIGUOUS,
                    ReviewWithholdings.BOT_AUTHOR,
                    ReviewWithholdings.BOT_REVIEWER,
                    ReviewWithholdings.OUTSIDE_REVIEW_SCOPE,
                    ReviewWithholdings.CONSENT_WITHHELD -> Step.NOT_PERMITTED;
            case ReviewWithholdings.WORKSPACE_INACTIVE -> Step.WORKSPACE_INACTIVE;
            case ReviewWithholdings.CHECKS_PENDING,
                    ReviewWithholdings.CHECKS_AWAITING_APPROVAL,
                    ReviewWithholdings.NO_CHECKS_REPORTED -> Step.WAIT_FOR_CHECKS;
            case ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED, ReviewWithholdings.ITEM_CAPABILITY_UNSUPPORTED ->
                Step.UNSUPPORTED_ITEM;
            case ReviewWithholdings.PRACTICE_STOPPED -> Step.PRACTICE_STOPPED;
            case ReviewWithholdings.MODEL_PURPOSE_UNKNOWN -> Step.UNKNOWN_MODEL_PURPOSE;
            case ReviewWithholdings.VERSION_UNAVAILABLE -> Step.VERSION_GONE;
            case ReviewWithholdings.COPY_AUTHORITY_UNAVAILABLE -> Step.TRY_AGAIN;
            default -> Step.OTHER;
        };
    }

    private static Map<String, Step> storedSteps() {
        var steps = new HashMap<String, Step>();
        for (var stop : ReviewStopReason.values()) steps.put(stop.name(), step(stop));
        for (var refusal : CandidateRefusal.values()) steps.put(refusal.wireValue(), step(refusal));
        return Map.copyOf(steps);
    }

    /**
     * The step of a stored withheld reason, as the trial service gives it to staff. A consent that is not in place
     * already reads as {@code ROLE_UNAVAILABLE}, and it would get the same step if it did not.
     */
    static Step step(String withheldReason) {
        var step = STORED_STEPS.get(withheldReason);
        return step != null ? step : withholding(withheldReason);
    }

    /**
     * The next step of a trial: none once it has an outcome, or while it has no reason. Otherwise the step of its
     * withheld reason, or of its stop reason when it has none.
     */
    static @Nullable String nextStep(
            boolean hasOutcome, @Nullable String withheldReason, @Nullable ReviewStopReason stopReason) {
        if (hasOutcome) return null;
        if (withheldReason != null) return step(withheldReason).name();
        return stopReason == null ? null : step(stopReason).name();
    }

    /**
     * The sentence of a next step, for the trial answer's {@code nextStepText}. It is fixed text of the step, the same
     * that {@link #nextStepText()} gives the output schema, never text from the trial.
     */
    static @Nullable String stepSentence(@Nullable String step) {
        return step == null ? null : Step.valueOf(step).text + ".";
    }

    /** The sentence of an outcome, for the trial answer's {@code outcomeText}: its {@link #meaning}, as a sentence. */
    static @Nullable String outcomeSentence(@Nullable ResultOutcome outcome) {
        if (outcome == null) return null;
        var meaning = meaning(outcome);
        return Character.toUpperCase(meaning.charAt(0)) + meaning.substring(1) + ".";
    }

    /** The withheld reason as the client reads it: a code in upper case, or UNKNOWN for text that is no code. */
    static @Nullable String withheldReason(@Nullable String stored) {
        if (stored == null) return null;
        return McpTool.code(LOWER_CODE.matcher(stored).matches() ? stored.toUpperCase(Locale.ROOT) : stored);
    }

    /** The JSON Schema values of a field that is never null. */
    static String values(Enum<?>[] values) {
        return Arrays.stream(values).map(value -> '"' + value.name() + '"').collect(Collectors.joining(", ", "[", "]"));
    }

    /** The JSON Schema values of a field that may be null. */
    static String valuesOrNull(Enum<?>[] values) {
        return Arrays.stream(values)
                .map(value -> '"' + value.name() + '"')
                .collect(Collectors.joining(", ", "[", ", null]"));
    }

    static String statusText() {
        var terminal = new ArrayList<String>();
        var open = new ArrayList<String>();
        for (var status : ReviewStatus.values()) (status.isTerminal() ? terminal : open).add(status.name());
        return words(terminal) + " are final. While the status is " + words(open)
                + ", read the trial again with get_practice_trial.";
    }

    static String outcomeText() {
        return Arrays.stream(ResultOutcome.values())
                        .map(outcome -> outcome.name() + ": " + meaning(outcome) + ".")
                        .collect(Collectors.joining(" "))
                + " null: no outcome yet, or none. Then read nextStep.";
    }

    static String nextStepText() {
        return "What to do after stopReason or withheldReason. null when the trial has an outcome, or has no reason. "
                + Arrays.stream(Step.values())
                        .map(step -> step.name() + ": " + step.text + ".")
                        .collect(Collectors.joining(" "));
    }

    /** "A, B and C". */
    private static String words(List<String> codes) {
        int last = codes.size() - 1;
        return last == 0 ? codes.getFirst() : String.join(", ", codes.subList(0, last)) + " and " + codes.get(last);
    }
}
