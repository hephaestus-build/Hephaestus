package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.delivery.contract.Messages;
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackThreadStateRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ThreadEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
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
    private final ThreadEvidence results;
    private final FeedbackVisibilityService visibility;
    private final FeedbackBasisRepository basis;
    private final EvidenceAuthorization authorization;
    private final FeedbackThreadEvidence evidence;
    private final Removals removals;
    private final FeedbackThreadStateRepository threadStates;
    private final FeedbackThreadMeters meters;
    private final Clock clock;

    record Plan(Feedback feedback, MessageOwner.Address address) {}

    @Transactional
    public @Nullable Plan plan(long workspaceId, UUID id, int generation, boolean resolved, boolean check) {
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
            if (!check) stop(row, resolved, FeedbackThreadStopReason.GONE);
            return null;
        }
        if (!check) {
            var refusal = refusal(row, copy);
            if (refusal == null && !permitted(workspaceId, owner, standing(workspaceId, owner, copy)))
                refusal = FeedbackThreadStopReason.NOT_PERMITTED;
            if (refusal != null) {
                stop(row, resolved, refusal);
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
    public MessageOwner.Permission mayGo(
            long workspaceId, UUID id, MessageOwner.ThreadPlace place, boolean resolved, int generation) {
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
                || owner.getDeveloperId() != place.accountId())
            return stop(row, resolved, FeedbackThreadStopReason.WITHDRAWN);
        var refusal = refusal(row, copy);
        if (refusal != null) return stop(row, resolved, refusal);
        var standing = standing(workspaceId, owner, copy);
        if (resolved && standing.verdict() != FeedbackThreadEvidence.Verdict.GONE)
            return stop(row, true, FeedbackThreadStopReason.WITHDRAWN);
        if (!permitted(workspaceId, owner, standing))
            return stop(row, resolved, FeedbackThreadStopReason.NOT_PERMITTED);
        if (!allowed) return stop(row, resolved, FeedbackThreadStopReason.PERSON_SUPPRESSED);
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
    public void ended(long workspaceId, UUID id, boolean resolved, MessageOwner.End end) {
        var row = resolutions.lockById(id, workspaceId).orElseThrow();
        var reason = end == MessageOwner.End.DONE ? null : FeedbackThreadStopReason.valueOf(end.name());
        row.record(reason, clock.instant());
        TransactionCallbacks.afterCommit(() -> meters.record(resolved, reason));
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
        if (row.getStopReason() == null) {
            var event = messages.attribute(workspaceId, id, true, null);
            TransactionCallbacks.afterCommit(
                    () -> meters.record(event.resolved(), FeedbackThreadStopReason.HUMAN_CONTROLLED));
        }
        row.record(FeedbackThreadStopReason.HUMAN_CONTROLLED, clock.instant());
        threadStates.protect(workspaceId, item, row.getThreadRef());
    }

    private MessageOwner.Permission stop(
            FeedbackThreadResolution row, boolean resolved, FeedbackThreadStopReason reason) {
        row.record(reason, clock.instant());
        TransactionCallbacks.afterCommit(() -> meters.record(resolved, reason));
        return MessageOwner.Permission.STOP;
    }

    /** Why the thread must not change now: a person took it over, or its feedback was withdrawn, removed or marked incorrect. */
    private @Nullable FeedbackThreadStopReason refusal(FeedbackThreadResolution row, FeedbackCopy copy) {
        if (resolutions.humanControlled(row.getWorkspaceId(), row.getItemId(), row.getThreadRef()))
            return FeedbackThreadStopReason.HUMAN_CONTROLLED;
        // A note whose own evidence a person marked incorrect is being retracted: its thread is no longer the claim.
        if ("GONE".equals(copy.getWanted())
                || copy.getRemovalAskedAt() != null
                || visibility.withdrawn(row.getWorkspaceId(), copy.getFeedbackId())
                || basis.isIncorrect(row.getWorkspaceId(), copy.getFeedbackId()))
            return FeedbackThreadStopReason.WITHDRAWN;
        return null;
    }

    /**
     * Whether the evidence of the change still permits feedback delivery: the results the note rests on, and the
     * results whose lineage decided that its problems are gone or back.
     */
    private FeedbackThreadEvidence.Standing standing(long workspaceId, Feedback owner, FeedbackCopy copy) {
        return evidence.standing(
                workspaceId, evidence.cited(workspaceId, owner.getReviewId(), owner.getId(), copy.getPosition()));
    }

    private boolean permitted(long workspaceId, Feedback owner, FeedbackThreadEvidence.Standing standing) {
        var support = new HashMap<UUID, ResultFacts>();
        results.basis(workspaceId, owner.getId()).forEach(result -> support.put(result.id(), result));
        // A deciding result replaces the same result of the basis.
        results.deciding(workspaceId, standing.deciding()).forEach(result -> support.put(result.id(), result));
        return !support.isEmpty()
                && authorization
                                .permitsAll(
                                        workspaceId,
                                        List.copyOf(support.values()),
                                        SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)
                                .size()
                        == support.size();
    }
}
