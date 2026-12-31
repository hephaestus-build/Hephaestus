package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import de.tum.cit.aet.hephaestus.actions.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.mentoring.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import java.util.Optional;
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
    public Optional<Long> connectionId(long workspaceId, UUID id) {
        return steps.connectionId(workspaceId, id);
    }

    @Override
    public MessageOwner.Permission mayGo(long workspaceId, UUID id, MessageOwner.ThreadPlace place, int generation) {
        return steps.mayGo(workspaceId, id, place, generation);
    }

    @Override
    public boolean hold(long workspaceId, UUID id) {
        return steps.hold(workspaceId, id);
    }

    @Override
    public void ended(long workspaceId, UUID id, MessageOwner.End end) {
        steps.ended(workspaceId, id, end);
    }

    @Override
    public void taken(long workspaceId, UUID id) {
        steps.taken(workspaceId, id);
    }

    @Override
    public MessageOwner.Destination place(long workspaceId, UUID id, int generation, boolean check) {
        var plan = steps.plan(workspaceId, id, generation, check);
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
        if (location == null
                || location.connectionId() != pinned.connectionId()
                || !location.provider().equals(pinned.tool())) return MessageOwner.Missing.UNAVAILABLE;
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
