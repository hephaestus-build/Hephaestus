package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The codes of a trial's status, reasons and outcome, and what each one tells an admin's MCP client. The output schema
 * lists them from the Java enums, so a new value reaches the client with the server that writes it. The switches below
 * have no default: a new stop reason or outcome does not compile until it has a next step.
 */
final class McpTrialCodes {

    /** The withheld reason of a stored reason that the client cannot read, such as one from before 1.0. */
    static final String UNKNOWN = "UNKNOWN";

    /** A reason stored in lower case, such as a candidate refusal, goes out in upper case. */
    private static final Pattern LOWER_CODE = Pattern.compile("[a-z][a-z0-9_]{0,63}");

    /** What the admin can do after a reason. No step names a person or a person's choice. */
    enum Step {
        AGAIN("The run did not finish. This says nothing about the work. Try again later, and read get_review_health"
                + " if it repeats"),
        CHANGED("Something that the trial depends on changed before it ended: the review settings, the review model,"
                + " the workspace's access or a source that the practice reads, or a newer review took the practice"
                + " over. Try again"),
        EVIDENCE("The sources could not be verified, or the captured evidence was too little or too large to measure."
                + " Try again after the work changes, or try other work"),
        CANCELLED("An admin cancelled the trial. Start a new one if you still need it"),
        BUDGET("The workspace's AI budget ran out. Try again when the budget allows it"),
        TEAM_AI("No team AI rule lets a model read this team's work. A workspace admin can change the team AI rule"),
        NOT_PERMITTED("Hephaestus may not review this work with this practice now. This says nothing about the work."
                + " Try other work"),
        CHECKS("The practice waits for the item's checks. Try again when they have finished"),
        UNFIT("The practice reads a source, or names a review event or role, that this kind of item does not offer."
                + " Change the practice, or try another kind of item"),
        VERSION("The submitted version that the trial read was withdrawn, erased or expired, or its item was removed."
                + " Try a version that can still be read"),
        REFUSED("Hephaestus refused the model's result because it did not pass the checks against the evidence, so"
                + " no outcome goes out. Make the criteria more precise, then try again"),
        WITHHELD("The result stays out of this answer. This says nothing about the work"),
        UNREADABLE("A reason that this client cannot read. Open the trial in the web app");

        private final String text;

        Step(String text) {
            this.text = text;
        }
    }

    /** What an outcome says about the work. */
    enum Meaning {
        NO_PROBLEM("the practice found no problem"),
        PROBLEM("it found a problem"),
        NO_RESULT("no result about the work");

        private final String text;

        Meaning(String text) {
            this.text = text;
        }
    }

    /** Every withheld reason that the client can receive, with its step, in a fixed order. */
    static final Map<String, Step> WITHHELD_REASONS = withheldReasons();

    private McpTrialCodes() {}

    static Step step(ReviewStopReason reason) {
        return switch (reason) {
            case TIMED_OUT,
                    EXECUTION_FAILED,
                    PREPARATION_FAILED,
                    PROCESSING_FAILED,
                    LEGACY_FAILURE,
                    EXECUTION_INCOMPLETE,
                    SUSPECT_LISTING,
                    USAGE_UNVERIFIABLE,
                    DEADLINE,
                    CANCELLED,
                    ENUMERATION_FAILED,
                    ENUMERATION_LIMIT,
                    NO_SCAN_PRACTICES,
                    MODEL_UNAVAILABLE,
                    ERROR,
                    LEGACY_SCOPE_UNKNOWN,
                    NO_SANDBOX_ROOM,
                    COMPOSITION_UNCONFIRMED,
                    PROVIDER_UNAVAILABLE,
                    NOT_RUN -> Step.AGAIN;
            case STALE_ROLLOUT_REVISION, REPLACED, MODEL_CHANGED, CONTRACT_CHANGED, SOURCES_MOVED, AUTHORITY_CHANGED ->
                Step.CHANGED;
            case READINESS_REFUSED, EVIDENCE_TOO_LARGE -> Step.EVIDENCE;
            case CANCELLED_BY_ADMIN -> Step.CANCELLED;
            case BUDGET -> Step.BUDGET;
            case TEAM_AI_NOT_PERMITTED -> Step.TEAM_AI;
            case PERSON_DATA_ERASED, PERSON_ATTRIBUTION_UNKNOWN -> Step.NOT_PERMITTED;
            case RESULT_WITHHELD -> Step.WITHHELD;
        };
    }

    static Meaning meaning(ResultOutcome outcome) {
        return switch (outcome) {
            case MET -> Meaning.NO_PROBLEM;
            case NOT_MET -> Meaning.PROBLEM;
            case DOES_NOT_APPLY, COULD_NOT_DETERMINE -> Meaning.NO_RESULT;
        };
    }

    /**
     * The reasons that a trial's membership can hold besides the stop reasons and the candidate refusals (see
     * {@link ReviewWithholdings}). A consent that is not in place reads as {@code ROLE_UNAVAILABLE} before it gets here.
     */
    private static Map<String, Step> withholdings() {
        var steps = new LinkedHashMap<String, Step>();
        Stream.of(
                        ReviewWithholdings.ROLE_UNAVAILABLE,
                        ReviewWithholdings.ROLE_AMBIGUOUS,
                        ReviewWithholdings.BOT_AUTHOR,
                        ReviewWithholdings.BOT_REVIEWER,
                        ReviewWithholdings.OUTSIDE_REVIEW_SCOPE,
                        ReviewWithholdings.WORKSPACE_INACTIVE)
                .forEach(code -> steps.put(code, Step.NOT_PERMITTED));
        Stream.of(
                        ReviewWithholdings.CHECKS_PENDING,
                        ReviewWithholdings.CHECKS_AWAITING_APPROVAL,
                        ReviewWithholdings.NO_CHECKS_REPORTED)
                .forEach(code -> steps.put(code, Step.CHECKS));
        Stream.of(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED, ReviewWithholdings.ITEM_CAPABILITY_UNSUPPORTED)
                .forEach(code -> steps.put(upper(code), Step.UNFIT));
        steps.put(ReviewWithholdings.VERSION_UNAVAILABLE, Step.VERSION);
        steps.put(ReviewWithholdings.COPY_AUTHORITY_UNAVAILABLE, Step.AGAIN);
        return steps;
    }

    private static Map<String, Step> withheldReasons() {
        var reasons = new LinkedHashMap<String, Step>();
        for (var stop : ReviewStopReason.values()) reasons.put(stop.name(), step(stop));
        for (var refusal : CandidateRefusal.values()) reasons.put(upper(refusal.wireValue()), Step.REFUSED);
        withholdings().forEach(reasons::putIfAbsent);
        reasons.put(UNKNOWN, Step.UNREADABLE);
        return Collections.unmodifiableMap(reasons);
    }

    /** The withheld reason as the client receives it: a code of {@link #WITHHELD_REASONS}, or {@link #UNKNOWN}. */
    static @Nullable String withheldReason(@Nullable String stored) {
        if (stored == null) return null;
        String code = LOWER_CODE.matcher(stored).matches() ? upper(stored) : stored;
        return WITHHELD_REASONS.containsKey(code) ? code : UNKNOWN;
    }

    private static String upper(String code) {
        return code.toUpperCase(Locale.ROOT);
    }

    /** The JSON Schema values of a code that is never null. */
    static String jsonValues(Collection<String> codes) {
        return codes.stream().map(code -> '"' + code + '"').collect(Collectors.joining(", ", "[", "]"));
    }

    /** The JSON Schema values of a code that may be null. */
    static String jsonValuesOrNull(Collection<String> codes) {
        return codes.stream().map(code -> '"' + code + '"').collect(Collectors.joining(", ", "[", ", null]"));
    }

    static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    static String statusText() {
        var codes = new LinkedHashMap<String, Boolean>();
        for (var status : ReviewStatus.values()) codes.put(status.name(), status.isTerminal());
        return grouped(codes, terminal -> terminal ? "final" : "read the trial again with get_practice_trial");
    }

    static String outcomeText() {
        var codes = new LinkedHashMap<String, Meaning>();
        for (var outcome : ResultOutcome.values()) codes.put(outcome.name(), meaning(outcome));
        return grouped(codes, meaning -> meaning.text)
                + " null: no outcome yet, or none: see stopReason, withheldReason and outcomeRemoved.";
    }

    static String reasonText() {
        return grouped(WITHHELD_REASONS, step -> step.text);
    }

    /** "A, B: text. C: text." for each group, in the order of each group's first code. */
    private static <G> String grouped(Map<String, G> codes, Function<G, String> text) {
        var groups = new LinkedHashMap<G, List<String>>();
        codes.forEach((code, group) ->
                groups.computeIfAbsent(group, any -> new ArrayList<>()).add(code));
        var sentences = new ArrayList<String>();
        groups.forEach((group, members) -> sentences.add(String.join(", ", members) + ": " + text.apply(group) + "."));
        return String.join(" ", sentences);
    }
}
