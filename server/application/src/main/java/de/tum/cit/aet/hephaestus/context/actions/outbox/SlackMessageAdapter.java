package de.tum.cit.aet.hephaestus.context.actions.outbox;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** One delivery path for notices, removals and channel announcements. Each stored kind keeps its own payload. */
public record SlackMessageAdapter(ActionKind kind, Owner owner) implements ToolActionAdapter {
    /** The outbox can repeat the deletion of a reply for a person's erasure. */
    public static final ActionKind REMOVE = ActionKind.readBack("SLACK_REMOVE", "slack", RestoreScopeRule.NOT_NEEDED)
            .wantedAgain()
            .removalRepeats();

    /** A durable Slack DM notice. An empty history cannot authorize another post after an unknown write. */
    public static final ActionKind NOTICE = ActionKind.readBack("SLACK_NOTICE", "notify", RestoreScopeRule.SOURCE_TIME)
            .wantedAgain();

    /** The consent announcement of one Slack channel setup, confirmed before ingestion starts. */
    public static final ActionKind CONSENT =
            ActionKind.readBack("SLACK_CONSENT", "channel", RestoreScopeRule.SOURCE_TIME);

    public static final Duration REREAD = Duration.ofMinutes(1);
    // Leave time for the write fence even if Slack limits the second page.
    private static final int LOOK_PAGES = 2;

    /** Only a complete history with no match returns null. */
    @FunctionalInterface
    public interface History {
        @Nullable
        ActionResult read(int pages);
    }

    public sealed interface Plan permits Finished, Post {}

    /** A refusal, a wait or the outcome of taking a reply back. */
    public record Finished(ActionResult result) implements Plan {}

    public record Post(History history, boolean checkEarlierKeys, Supplier<ActionResult> send) implements Plan {}

    /** The owner supplies the content and its proof, and reaches Slack through the workspace's client. */
    public interface Owner {
        boolean mayGo(ActionKind kind, long workspace, JsonNode payload, boolean started);

        /** Why a switch keeps the post back, or null. Asked in the transaction that starts the write. */
        default @Nullable ActionStopReason switchedOff(ActionKind kind, long workspace, JsonNode payload) {
            return null;
        }
        /** Whether an admin holds the connection to Slack. */
        boolean paused(long workspace);

        Plan prepare(ActionAttempt attempt);

        ActionResult confirmAnnouncement(ActionAttempt attempt, ActionResult.Done posted);

        CheckResult check(ActionCheck check);

        void hold(ActionRef action);

        void ended(ActionEnded ended);
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return owner.mayGo(kind, Objects.requireNonNull(workspaceId), payload, writeStarted);
    }

    @Override
    public @Nullable ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return owner.switchedOff(kind, Objects.requireNonNull(workspaceId), payload);
    }

    @Override
    public InactiveWorkspace whileInactive(String key, JsonNode payload) {
        if (kind.equals(CONSENT)) return InactiveWorkspace.WAITS;
        if (kind.equals(REMOVE)) return InactiveWorkspace.ADAPTER_DECIDES;
        return InactiveWorkspace.WITHHELD;
    }

    /** A removal goes out also through a paused connection: an erasure does not wait for an admin. */
    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        return !kind.equals(REMOVE) && owner.paused(Objects.requireNonNull(workspaceId));
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        var result = switch (owner.prepare(attempt)) {
            case Finished finished -> finished.result();
            case Post post -> post(attempt, post);
        };
        if (!kind.equals(CONSENT)) return result;
        if (result instanceof ActionResult.Done done) return owner.confirmAnnouncement(attempt, done);
        if (result instanceof ActionResult.Cancelled stopped && stopped.reason() == ActionStopReason.WORKSPACE_INACTIVE)
            return new ActionResult.NotWritten(ActionExecutor.UNTIL_RESUME);
        return result;
    }

    private ActionResult post(ActionAttempt attempt, Post post) {
        if (attempt.writeStarted() || post.checkEarlierKeys()) {
            var found = post.history().read(kind.equals(CONSENT) ? 20 : 1);
            if (found != null) return found;
            if (attempt.writeStarted()) return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        } else if (attempt.lookFirst()) {
            // A new revision may post when this best-effort look for the previous revision fails.
            var found = post.history().read(LOOK_PAGES);
            if (found instanceof ActionResult.Done) return found;
        }
        return post.send().get();
    }

    @Override
    public CheckResult check(ActionCheck check) {
        return owner.check(check);
    }

    /** The restored database can predate both the post and a deletion at Slack. A new source had no such post. */
    public static CheckResult.Decision missing(ActionCheck check, @Nullable Instant sourceTime) {
        return sourceTime != null && !sourceTime.isBefore(check.barrierHeldSince())
                ? new CheckResult.Absent()
                : new CheckResult.Unprovable("SLACK_MESSAGE_NOT_FOUND");
    }

    @Override
    public void holdOwner(ActionRef action) {
        owner.hold(action);
    }

    @Override
    public void ended(ActionEnded ended) {
        owner.ended(ended);
    }
}
