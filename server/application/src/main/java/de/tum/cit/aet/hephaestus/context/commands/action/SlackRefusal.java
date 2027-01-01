package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A write that Slack refused for good. {@code error} is Slack's error code, or {@code other} for free text of Slack. */
public record SlackRefusal(String error) {
    private static final Logger log = LoggerFactory.getLogger(SlackRefusal.class);
    private static final Pattern CODE = Pattern.compile("[a-z_]{1,64}");

    public SlackRefusal {
        error = isCode(error) ? error : "other";
    }

    /** Whether this is an error code, not free text of Slack, so that a log record or a stored reason can hold it. */
    public static boolean isCode(String error) {
        return CODE.matcher(error).matches();
    }

    /** Records the refusal, and ends the action. */
    public ActionResult end(ActionAttempt attempt) {
        recordFor(attempt);
        return new ActionResult.Failed(ActionStopReason.REJECTED);
    }

    /** Records the refusal of an action that settles in its own way. */
    public void recordFor(ActionAttempt attempt) {
        log.atWarn()
                .addKeyValue("event.name", "slack.write.refused")
                .addKeyValue("action.id", attempt.id())
                .addKeyValue("action.kind", attempt.kind().name())
                .addKeyValue("workspace.id", attempt.workspaceId())
                .addKeyValue("slack.error", error)
                .log("Slack refused a write");
    }
}
