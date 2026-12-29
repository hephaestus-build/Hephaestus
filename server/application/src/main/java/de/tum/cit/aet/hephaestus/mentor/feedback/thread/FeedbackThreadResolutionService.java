package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Resolves the place outside the database steps. Pinning the work can call its provider. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackThreadResolutionService implements MessageOwner.Threads {
    private final FeedbackThreadSteps steps;
    private final FeedbackTargetResolver targets;
    private final Evidence work;

    @Override
    public MessageOwner.Permission mayGo(
            long workspaceId, UUID id, MessageOwner.ThreadPlace place, boolean resolved, int generation) {
        return steps.mayGo(workspaceId, id, place, resolved, generation);
    }

    @Override
    public boolean hold(long workspaceId, UUID id) {
        return steps.hold(workspaceId, id);
    }

    @Override
    public void ended(long workspaceId, UUID id, boolean resolved, MessageOwner.End end) {
        steps.ended(workspaceId, id, resolved, end);
    }

    @Override
    public void taken(long workspaceId, UUID id) {
        steps.taken(workspaceId, id);
    }

    @Override
    public MessageOwner.Destination place(long workspaceId, UUID id, int generation, boolean resolved, boolean check) {
        var plan = steps.plan(workspaceId, id, generation, resolved, check);
        if (plan == null) return MessageOwner.Missing.OBSOLETE;
        try {
            var target = targets.resolveExisting(plan.feedback());
            var location = target.place();
            var connection = target.integration();
            if (location == null
                    || connection.workspaceId() != workspaceId
                    || target.item().workspaceId() != workspaceId) return MessageOwner.Missing.UNAVAILABLE;
            return new MessageOwner.ThreadPlace(
                    workspaceId,
                    target.item().itemId(),
                    plan.feedback().getDeveloperId(),
                    connection.kind().name(),
                    connection.connectionId(),
                    connection.providerAccountId(),
                    location.serverUrl(),
                    location.subject(),
                    plan.address(),
                    target.version().value(),
                    target.version().baseVersion());
        } catch (FeedbackTargetResolver.TargetUnavailable unavailable) {
            return unavailable.reason() == FeedbackStopReason.ITEM_GONE
                    ? MessageOwner.Missing.GONE
                    : MessageOwner.Missing.UNAVAILABLE;
        }
    }

    @Override
    public MessageOwner.Destination current(MessageOwner.ThreadPlace pinned) {
        var location = work.place(pinned.workspaceId(), pinned.itemId(), pinned.version(), pinned.baseVersion())
                .orElse(null);
        if (location == null || !location.provider().equals(pinned.tool())) return MessageOwner.Missing.UNAVAILABLE;
        return new MessageOwner.ThreadPlace(
                pinned.workspaceId(),
                pinned.itemId(),
                pinned.accountId(),
                pinned.tool(),
                pinned.connectionId(),
                pinned.providerAccountId(),
                location.serverUrl(),
                location.subject(),
                pinned.address(),
                pinned.version(),
                pinned.baseVersion());
    }
}
