package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.node.ObjectNode;

/**
 * The scope of a send that takes back only the comments that rest on a marked result ({@link
 * FeedbackSendQueue#queueMarkRemoval}). Each other send works on all copies of its feedback.
 */
public final class MarkRemovalScope {
    private static final String ONLY_MARKED = "onlyMarked";

    private MarkRemovalScope() {}

    static void write(ObjectNode payload) {
        payload.put(ONLY_MARKED, true);
    }

    public static boolean onlyMarked(ActionAttempt send) {
        return send.payload().path(ONLY_MARKED).asBoolean(false);
    }

    /** The copies among {@code own} that this send leaves alone. */
    public static Set<UUID> untouched(
            ActionAttempt send, Feedback row, Collection<FeedbackCopy> own, FeedbackCopyRepository copies) {
        if (!onlyMarked(send)) return Set.of();
        var marked = copies.incorrectCopyIds(row.getWorkspaceId(), row.getId());
        return own.stream()
                .map(FeedbackCopy::getId)
                .filter(id -> !marked.contains(id))
                .collect(Collectors.toUnmodifiableSet());
    }
}
