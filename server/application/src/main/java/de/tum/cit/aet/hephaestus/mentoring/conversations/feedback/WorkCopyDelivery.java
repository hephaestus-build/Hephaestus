package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import java.util.Collection;
import java.util.UUID;

record WorkCopyDelivery(long workspaceId, String providerTarget, long accountId) {
    private static final String OBLIGATION = "package";

    static String part(FeedbackCopy copy) {
        return switch (copy.getKind()) {
            case SUMMARY -> "summary";
            case LINE_NOTE -> "line-" + copy.getPosition();
            case FILE_NOTE -> "file-" + copy.getPosition();
            case CHAT_TURN -> throw new IllegalStateException("A chat turn has no copy on the work.");
        };
    }

    String lane() {
        return DeliveryKeys.copyLane(workspaceId, providerTarget, accountId, OBLIGATION);
    }

    String key(FeedbackSendAction operation, Collection<UUID> problemIds, int generation) {
        if (operation != FeedbackSendAction.POST && operation != FeedbackSendAction.EDIT)
            throw new IllegalArgumentException("Only a post or edit writes a copy on the work.");
        var digest = DeliveryKeys.problemSetDigest(
                problemIds.stream().map(UUID::toString).distinct().sorted().toList());
        return DeliveryKeys.key(
                DeliveryKeys.Kind.WORK,
                workspaceId,
                providerTarget,
                Long.toString(accountId),
                "ON_WORK",
                OBLIGATION,
                operation.name(),
                digest,
                Integer.toString(generation));
    }
}
