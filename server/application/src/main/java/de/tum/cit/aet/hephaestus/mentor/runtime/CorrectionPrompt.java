package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The prompt of the one correction call: the session's own prompt, then the refused answer and why it was refused. It
 * adds only what the model wrote and what the check of that session said, so it reads nothing that the session did not.
 *
 * @param refused the arguments of the refused answer, or null when the model did not call the tool
 */
record CorrectionPrompt(
        ReviewModelCalls.Prompt first, @Nullable String refused, List<String> errors)
        implements ReviewModelCalls.Prompt {
    CorrectionPrompt {
        errors = List.copyOf(errors);
    }

    @Override
    public ReviewModelCalls.Session session() {
        return first.session();
    }

    @Override
    public String system() {
        return first.system();
    }

    /** The session's input stays the beginning, so a provider can serve it from its prompt cache. */
    @Override
    public String input() {
        String answer = refused == null
                ? "You gave an answer without calling " + toolName() + ", so nothing was stored."
                : "Your answer was refused, and nothing was stored. You sent:\n" + refused + "\n\nWhy it was refused:\n"
                        + errors.stream().map(error -> "- " + error).collect(Collectors.joining("\n"));
        return first.input() + "\n\n" + answer + "\n\nCall " + toolName()
                + " once more with the whole corrected answer. Change only what was refused. This is your last call.";
    }

    @Override
    public String toolName() {
        return first.toolName();
    }

    @Override
    public String toolDescription() {
        return first.toolDescription();
    }

    @Override
    public String toolParameters() {
        return first.toolParameters();
    }

    /** The prompt holds a person's data, so no log line may print it. */
    @Override
    public String toString() {
        return "CorrectionPrompt[session=" + session() + "]";
    }
}
