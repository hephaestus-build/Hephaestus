package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadChange;
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackThreadStateRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ThreadEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The database steps of one thread change, each in a transaction of its own. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackThreadSteps {
    private static final Duration REREAD = Duration.ofSeconds(30);
    private static final Duration HELD = Duration.ofMinutes(5);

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

    record Plan(Feedback feedback, CopyReceipt copy, boolean resolved) {}

    /** The account that writes a change, its provider, and whether that provider lets Hephaestus reopen a thread. */
    record Writer(IntegrationKind provider, boolean reopens, String actor) {}

    /** The feedback and copy that the current ask changes, or null when the ask stopped or another replaced it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable Plan plan(long workspaceId, FeedbackThreadResolver.Payload ask) {
        var row = resolutions.lockById(ask.resolutionId(), workspaceId).orElse(null);
        if (row == null || !row.current(ask.generation())) return null;
        var copy = boundCopy(row);
        if (copy == null) return stopped(row, ask, FeedbackThreadStopReason.GONE);
        var refusal = refusal(row, copy);
        if (refusal != null) return stopped(row, ask, refusal);
        var owner = feedback.findByIdAndWorkspaceId(copy.getFeedbackId(), workspaceId)
                .orElse(null);
        if (owner == null) return stopped(row, ask, FeedbackThreadStopReason.GONE);
        if (!permitted(workspaceId, owner, standing(workspaceId, owner, copy)))
            return stopped(row, ask, FeedbackThreadStopReason.NOT_PERMITTED);
        return copyPlan(row, owner, copy);
    }

    /**
     * Reads a check's work and note without changing the ask. Null when the ask has nothing left to write: it stopped,
     * another replaced it, or its note is gone.
     */
    @Transactional(readOnly = true)
    public @Nullable Plan checkPlan(long workspaceId, FeedbackThreadResolver.Payload ask) {
        var row = resolutions
                .findByIdAndWorkspaceId(ask.resolutionId(), workspaceId)
                .orElse(null);
        if (row == null || !row.current(ask.generation())) return null;
        var copy = boundCopy(row);
        if (copy == null) return null;
        return feedback.findByIdAndWorkspaceId(copy.getFeedbackId(), workspaceId)
                .map(owner -> copyPlan(row, owner, copy))
                .orElse(null);
    }

    /** A restore check can confirm the requested state without a new write. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmed(long workspaceId, FeedbackThreadResolver.Payload ask) {
        resolutions.lockById(ask.resolutionId(), workspaceId).ifPresent(row -> confirm(row, ask));
    }

    /** Locks the thread's row, before the outbox locks its action to end it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long workspaceId, UUID resolutionId) {
        resolutions.lockById(resolutionId, workspaceId);
    }

    private @Nullable FeedbackCopy boundCopy(FeedbackThreadResolution row) {
        return copies.findByIdAndWorkspaceId(row.getCopyId(), row.getWorkspaceId())
                .filter(copy -> copy.getState() == FeedbackCopyState.POSTED
                        && copy.getExternalRef() != null
                        && row.getThreadRef().equals(copy.getThreadRef()))
                .orElse(null);
    }

    private static Plan copyPlan(FeedbackThreadResolution row, Feedback owner, FeedbackCopy copy) {
        return new Plan(
                owner,
                new CopyReceipt(
                        copy.getId(),
                        CopyDisposition.POSTED,
                        copy.getExternalRef(),
                        copy.getExternalUrl(),
                        true,
                        null,
                        copy.getThreadRef()),
                row.isResolved());
    }

    /**
     * Records the writing account and the write fence together, just before the provider call. It checks again what
     * can change while the provider is asked who the account is: the owning copy, a person's control, withdrawal, an
     * incorrect mark, the delivery permission of the evidence and the developer's data hold. Null lets the write go
     * ahead.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable ActionResult begin(
            long workspaceId,
            FeedbackThreadResolver.Payload ask,
            Writer writer,
            ActionAttempt attempt,
            long developer) {
        var row = resolutions.lockById(ask.resolutionId(), workspaceId).orElse(null);
        if (row == null || !row.current(ask.generation()))
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        var copy = copies.findById(row.getCopyId())
                .filter(found -> found.getWorkspaceId() == workspaceId)
                .orElse(null);
        var owner = copy == null
                ? null
                : feedback.findByIdAndWorkspaceId(copy.getFeedbackId(), workspaceId)
                        .orElse(null);
        var refusal = copy == null || owner == null ? FeedbackThreadStopReason.GONE : refusal(row, copy);
        // The permission of the evidence, and for a resolve its proof, can change while the provider is asked who the
        // account is, or while a deferred attempt waits.
        if (refusal == null) {
            var standing = standing(workspaceId, Objects.requireNonNull(owner), Objects.requireNonNull(copy));
            if (row.isResolved() && standing.verdict() != FeedbackThreadEvidence.Verdict.GONE)
                refusal = FeedbackThreadStopReason.WITHDRAWN;
            else if (!permitted(workspaceId, owner, standing)) refusal = FeedbackThreadStopReason.NOT_PERMITTED;
        }
        if (refusal == null && !removals.holdForAccount(developer, Removals.AccountWrite.CONTENT))
            refusal = FeedbackThreadStopReason.PERSON_SUPPRESSED;
        if (refusal != null) {
            stopped(row, ask, refusal);
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        }
        if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
        row.begin(ask.generation(), writer, clock.instant());
        return null;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ActionResult settle(long workspaceId, FeedbackThreadResolver.Payload ask, ThreadChange change) {
        var row = resolutions.lockById(ask.resolutionId(), workspaceId).orElse(null);
        return switch (change.outcome()) {
            case DONE -> {
                if (row != null) confirm(row, ask);
                yield new ActionResult.Done(null);
            }
            case GONE -> {
                if (row != null) stopped(row, ask, FeedbackThreadStopReason.GONE);
                yield new ActionResult.Failed(ActionStopReason.ABSENT);
            }
            case NOT_OWNED -> {
                if (row != null) stopped(row, ask, FeedbackThreadStopReason.UNSUPPORTED);
                yield new ActionResult.Failed(ActionStopReason.REJECTED);
            }
            case WRITTEN_BY_ANOTHER_ACCOUNT -> {
                if (row != null) stopped(row, ask, FeedbackThreadStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
                yield new ActionResult.Failed(ActionStopReason.REJECTED);
            }
            case REPLIED -> {
                if (row != null) stopped(row, ask, FeedbackThreadStopReason.REPLIED);
                yield new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            }
            case TAKEN -> {
                // A person resolved the thread, and its event may never reach Hephaestus: hand it over here. That holds
                // whichever ask found it, so even a superseded ask hands the thread over.
                if (row != null) {
                    if (row.current(ask.generation()))
                        meters.record(row.isResolved(), FeedbackThreadStopReason.HUMAN_CONTROLLED);
                    row.handOver(clock.instant());
                    threadStates.protect(workspaceId, row.getItemId(), row.getThreadRef());
                }
                yield new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
            }
            case DEFERRED -> new ActionResult.NotWritten(HELD);
            case TRANSIENT -> new ActionResult.Reread(REREAD);
        };
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void stop(long workspaceId, FeedbackThreadResolver.Payload ask, FeedbackThreadStopReason reason) {
        resolutions.lockById(ask.resolutionId(), workspaceId).ifPresent(row -> stopped(row, ask, reason));
    }

    /** Records the failure in the transaction that ended the action, which already holds the row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void failed(long workspaceId, FeedbackThreadResolver.Payload ask) {
        resolutions
                .lockById(ask.resolutionId(), workspaceId)
                .ifPresent(row -> stopped(row, ask, FeedbackThreadStopReason.FAILED));
    }

    private void confirm(FeedbackThreadResolution row, FeedbackThreadResolver.Payload ask) {
        if (row.current(ask.generation())) {
            row.done(ask.generation(), clock.instant());
            meters.record(row.isResolved(), null);
        }
    }

    /** Why the thread must not change now: a person took it over, or its feedback was withdrawn, removed or marked incorrect. */
    private @Nullable FeedbackThreadStopReason refusal(FeedbackThreadResolution row, FeedbackCopy copy) {
        if (resolutions.humanControlled(row.getWorkspaceId(), row.getItemId(), row.getThreadRef()))
            return FeedbackThreadStopReason.HUMAN_CONTROLLED;
        // A note whose own evidence a person marked incorrect is being retracted: its thread is no longer the claim.
        if (copy.getRemovalAskedAt() != null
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

    private @Nullable Plan stopped(
            FeedbackThreadResolution row, FeedbackThreadResolver.Payload ask, FeedbackThreadStopReason reason) {
        if (!row.current(ask.generation())) return null;
        row.stop(ask.generation(), reason, clock.instant());
        meters.record(row.isResolved(), reason);
        return null;
    }
}
