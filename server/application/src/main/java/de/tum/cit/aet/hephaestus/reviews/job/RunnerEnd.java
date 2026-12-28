package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Why the review sandbox says its runner stopped, from the closed codes it records as {@code end} in runner-debug.json.
 * The sandbox writes that file, so only codes of the runner's own diagnostic vocabulary are shown.
 */
final class RunnerEnd {
    /** The capture key of a review program's crash in a running attempt. */
    static final String PROGRAM_FAILURE_KEY = "programFailure";

    /** The vocabulary of the runner's diagnostics: the one home of its error kinds and stop reasons. */
    private static final String VOCABULARY = "agent/pi-diagnostics.json";

    private static final Set<String> ERRORS;
    private static final Set<String> REASONS;

    static {
        try (InputStream file =
                Objects.requireNonNull(RunnerEnd.class.getClassLoader().getResourceAsStream(VOCABULARY))) {
            JsonNode fields = new ObjectMapper().readTree(file).path("fields");
            ERRORS = values(fields.path("error"));
            REASONS = values(fields.path("reason"));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private RunnerEnd() {}

    private static Set<String> values(JsonNode list) {
        Set<String> values = new HashSet<>();
        list.forEach(value -> values.add(value.asString()));
        return Set.copyOf(values);
    }

    /**
     * The sentence for a failed attempt's error; null when the runner recorded no reason that this exit carries. Only a
     * runner that exits with its own failure codes says why: 1 for no result, 2 for an unexpected error.
     */
    static @Nullable String describe(int exitCode, Map<String, Object> output) {
        if (!(output.get("runnerDebug") instanceof Map<?, ?> debug) || !(debug.get("end") instanceof Map<?, ?> end))
            return null;
        String event = String.valueOf(end.get("event"));
        @Nullable String error = known(end.get("error"), ERRORS);
        if (exitCode == 1 && event.equals("review.failed")) {
            return switch (String.valueOf(known(end.get("reason"), REASONS))) {
                case "no_practice" ->
                    error == null
                            ? "No practice produced a result."
                            : "No practice produced a result: a review session stopped on an unexpected error (" + error
                                    + ").";
                case "ceiling_before_start" -> "The attempt's time ran out before the review started.";
                default -> null;
            };
        }
        if (exitCode == 2 && (event.equals("review.fatal") || event.equals("review.unhandled_rejection")))
            return error == null
                    ? "The review sandbox stopped on an unexpected error."
                    : "The review sandbox stopped on an unexpected error (" + error + ").";
        return null;
    }

    /** A review program's crash as the review kind reports it with the run's end. */
    private static final Pattern PROGRAM_FAILURE = Pattern.compile("(init|run):(.+)");

    /**
     * The review kind's cause for a crash record that was not a small regular file. The sandbox shares the record's
     * path with model-driven code, so the kind never reads such a record.
     */
    static final String UNREADABLE_PROGRAM_FAILURE = "record:unreadable";

    /**
     * The crash of the program that prepares the workspace ({@code init}) or starts the runner ({@code run}), as
     * {@code <program>:<error kind>}, or {@link #UNREADABLE_PROGRAM_FAILURE}; null for any other cause, or an error
     * kind outside the runner's vocabulary.
     */
    static @Nullable String programFailure(@Nullable String cause) {
        if (cause == null) return null;
        if (cause.equals(UNREADABLE_PROGRAM_FAILURE)) return cause;
        var parts = PROGRAM_FAILURE.matcher(cause);
        return parts.matches() && ERRORS.contains(parts.group(2)) ? cause : null;
    }

    static String workflowFailure(int attempt, int spent, @Nullable String answer) {
        var diagnosis = JsonNodeFactory.instance
                .objectNode()
                .put("attempt", attempt)
                .put("spent", spent)
                .put("failure", "WORKFLOW_FAILED");
        if (answer != null && !answer.isBlank()) diagnosis.put("message", CredentialForm.mask(answer));
        return diagnosis.toString();
    }

    /** The queued job's failure message, with its last attempt's crash when one was recorded. */
    static String retriesExhausted(ReviewJob job, int spentAttempts) {
        String why = describeProgramFailure(job.getCapture(), spentAttempts - 1);
        return why == null ? ReviewRunKind.RETRIES_EXHAUSTED : ReviewRunKind.RETRIES_EXHAUSTED + " " + why;
    }

    /**
     * Why the attempts ended, for a job whose retries ran out; null when the review programs of the attempt that spent
     * the last retry did not record a crash. The record names the retries spent before its attempt ({@code spent}), not
     * the lease epoch: a claim that waits raises the epoch, but runs no attempt and spends no retry.
     */
    static @Nullable String describeProgramFailure(@Nullable JsonNode capture, int spentBeforeLastAttempt) {
        JsonNode record = capture == null ? null : capture.get(PROGRAM_FAILURE_KEY);
        if (record == null || record.path("spent").asInt(-1) != spentBeforeLastAttempt) return null;
        JsonNode recorded = record.get("failure");
        if ("WORKFLOW_FAILED".equals(record.path("failure").asString("")))
            return "The workflow failed in the last attempt.";
        String failure = programFailure(recorded != null && recorded.isString() ? recorded.asString() : null);
        if (failure == null) return null;
        if (failure.equals(UNREADABLE_PROGRAM_FAILURE))
            return "The last attempt's review sandbox left a crash record that could not be read.";
        var parts = PROGRAM_FAILURE.matcher(failure);
        if (!parts.matches()) return null;
        String step = parts.group(1).equals("init") ? "prepared the attempt's workspace" : "ran the review";
        return "The last attempt's review sandbox stopped on an unexpected error (" + parts.group(2) + ") while it "
                + step + ".";
    }

    private static @Nullable String known(@Nullable Object value, Set<String> vocabulary) {
        return value instanceof String code && vocabulary.contains(code) ? code : null;
    }
}
