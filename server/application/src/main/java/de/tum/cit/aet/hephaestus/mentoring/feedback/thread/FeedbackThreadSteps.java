package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.actions.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.actions.contract.Messages;
import de.tum.cit.aet.hephaestus.mentoring.adapter.FeedbackThreadStateRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackThreadSteps {
    private final ItemIndexService items;
    private final Messages.Threads messages;
    private final FeedbackThreadResolutionRepository resolutions;
    private final FeedbackCopyRepository copies;
    private final FeedbackRepository feedback;
    private final FeedbackThreadPermission permission;
    private final Removals removals;
    private final FeedbackThreadStateRepository threadStates;
    private final FeedbackThreadMeters meters;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Optional<Long> connectionId(long workspaceId, UUID id) {
        return resolutions
                .location(workspaceId, id)
                .flatMap(location -> items.find(workspaceId, location.getItemId()))
                .map(ItemIndexService.IndexedItem::connectionId);
    }

    record Plan(Feedback feedback, MessageOwner.Address address) {}

    @Transactional
    public @Nullable Plan plan(long workspaceId, UUID id, int generation, boolean check) {
        var row = check
                ? resolutions.findByIdAndWorkspaceId(id, workspaceId).orElse(null)
                : resolutions.lockById(id, workspaceId).orElse(null);
        if (row == null || row.getStopReason() != null || (!check && !messages.current(workspaceId, id, generation)))
            return null;
        var copy = boundCopy(row);
        var owner = copy == null
                ? null
                : feedback.findByIdAndWorkspaceId(copy.getFeedbackId(), workspaceId)
                        .orElse(null);
        if (copy == null || owner == null) {
            if (!check) stop(row, FeedbackThreadStopReason.GONE);
            return null;
        }
        if (!check) {
            var refusal = permission.refusal(row, owner, copy, false);
            if (refusal != null) {
                stop(row, refusal);
                return null;
            }
        }
        return new Plan(owner, new MessageOwner.Address(copy.getId(), row.getThreadRef(), copy.getExternalRef()));
    }

    private @Nullable FeedbackCopy boundCopy(FeedbackThreadResolution row) {
        return copies.findByIdAndWorkspaceId(row.getCopyId(), row.getWorkspaceId())
                .filter(copy -> copy.hasPostingReceipt() && row.getThreadRef().equals(copy.getThreadRef()))
                .orElse(null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public MessageOwner.Permission mayGo(long workspaceId, UUID id, MessageOwner.ThreadPlace place, int generation) {
        boolean allowed = removals.holdForAccount(place.accountId(), Removals.AccountWrite.CONTENT);
        items.lock(workspaceId, place.itemId());
        var owner = resolutions
                .feedbackId(workspaceId, id)
                .flatMap(feedbackId -> feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId))
                .orElse(null);
        var row = resolutions.lockById(id, workspaceId).orElse(null);
        if (row == null || row.getStopReason() != null || !messages.current(workspaceId, id, generation))
            return MessageOwner.Permission.STOP;
        var copy = boundCopy(row);
        if (owner == null
                || copy == null
                || !owner.getId().equals(copy.getFeedbackId())
                || row.getItemId() != place.itemId()
                || !Objects.equals(owner.getItemId(), place.itemId())
                || !row.getThreadRef().equals(place.address().threadRef())
                || owner.getDeveloperId() != place.accountId()) return stop(row, FeedbackThreadStopReason.WITHDRAWN);
        var refusal = permission.refusal(row, owner, copy, true);
        if (refusal != null) return stop(row, refusal);
        if (!allowed) return stop(row, FeedbackThreadStopReason.PERSON_SUPPRESSED);
        if (!copy.getId().equals(place.address().copyId())
                || !Objects.equals(copy.getExternalRef(), place.address().externalRef()))
            return MessageOwner.Permission.REPLAN;
        row.record(null, clock.instant());
        return MessageOwner.Permission.GO;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long workspaceId, UUID id) {
        var row = resolutions.lockById(id, workspaceId).orElse(null);
        return row != null && row.getStopReason() == null;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(long workspaceId, UUID id, MessageOwner.End end) {
        var row = resolutions.lockById(id, workspaceId).orElseThrow();
        var reason = end == MessageOwner.End.DONE ? null : FeedbackThreadStopReason.valueOf(end.name());
        row.record(reason, clock.instant());
        TransactionCallbacks.afterCommit(() -> meters.record(reason));
    }

    /** Even a superseded request can discover a person's change. */
    @Transactional
    public void taken(long workspaceId, UUID id) {
        var location = resolutions.location(workspaceId, id).orElse(null);
        if (location == null) return;
        long item = location.getItemId();
        items.lock(workspaceId, item);
        threadStates.hold(workspaceId, item, location.getThreadRef());
        var row = resolutions.lockById(id, workspaceId).orElse(null);
        if (row == null) return;
        if (row.getStopReason() == null)
            TransactionCallbacks.afterCommit(() -> meters.record(FeedbackThreadStopReason.HUMAN_CONTROLLED));
        row.record(FeedbackThreadStopReason.HUMAN_CONTROLLED, clock.instant());
        threadStates.protect(workspaceId, item, row.getThreadRef());
    }

    private MessageOwner.Permission stop(FeedbackThreadResolution row, FeedbackThreadStopReason reason) {
        row.record(reason, clock.instant());
        TransactionCallbacks.afterCommit(() -> meters.record(reason));
        return MessageOwner.Permission.STOP;
    }
}
