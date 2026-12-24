package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The prompt of a correction call: the session's own prompt, then the last answer and what its check said. It adds only
 * what the model wrote and what the check of that session said, so it reads nothing that the session did not.
 *
 * @param sent the arguments of the last answer, or null when the model did not call the tool
 * @param reasons why the answer was refused, or how it can improve
 * @param accepted whether the answer passed the check, so it stands when the next one does not pass
 * @param last whether no further correction follows
 */
record CorrectionPrompt(
        ReviewModelCalls.Prompt first, @Nullable String sent, List<String> reasons, boolean accepted, boolean last)
        implements ReviewModelCalls.Prompt {
    CorrectionPrompt {
        reasons = List.copyOf(reasons);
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
        String listed = reasons.stream().map(reason -> "- " + reason).collect(Collectors.joining("\n"));
        String answer;
        if (sent == null) answer = "You gave an answer without calling " + toolName() + ", so nothing was stored.";
        else if (accepted)
            answer = "Your answer passed the check. You sent:\n" + sent + "\n\nRead it again:\n" + listed;
        else
            answer = "Your answer was refused, and nothing was stored. You sent:\n" + sent + "\n\nWhy it was refused:\n"
                    + listed;
        return first.input() + "\n\n" + answer + "\n\nCall " + toolName()
                + " once more with the whole answer. Change only what is named here."
                + (last ? " This is your last call." : "");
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
