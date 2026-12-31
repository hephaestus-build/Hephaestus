package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import de.tum.cit.aet.hephaestus.actions.contract.Messages;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.result.ThreadEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Resolves the developer's threads when every problem their notes cite is No longer present.
 * The decision runs after the commit through the event publication registry.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackThreadResolver {
    private final FeedbackThreadResolutionRepository resolutions;
    private final FeedbackBasisRepository basis;
    private final FeedbackRepository feedback;
    private final ThreadEvidence results;
    private final FeedbackThreadEvidence evidence;
    private final ItemIndexService itemLocks;
    private final Messages.Threads messages;
    private final Clock clock;

    @ApplicationModuleListener
    public void admitted(ResultsAdmitted event) {
        // A result without a sighting changes the state of no problem.
        for (var result : event.results())
            if (!result.problems().isEmpty()) decide(event.workspaceId(), result.resultId(), null);
    }

    @ApplicationModuleListener
    public void marked(ResultMarkChanged mark) {
        if (mark.kind() == ResultMarkKind.INCORRECT) decide(mark.workspaceId(), mark.resultId(), mark);
    }

    private void decide(long workspaceId, UUID resultId, @Nullable ResultMarkChanged mark) {
        var owner = results.owner(workspaceId, resultId).orElse(null);
        if (owner == null || owner.developerId() == null) return;
        long developerId = owner.developerId();
        long itemId = owner.itemId();
        // The item lock is the admission's: standing is read and acted on while no newer result of the item can commit,
        // and while no other decision for the item runs, also for a thread that has no row yet.
        itemLocks.lock(workspaceId, itemId);
        // A publication can wait behind a later mark or removal, also while it waits for the item.
        if (mark != null && basis.hasIncorrectResults(workspaceId, List.of(resultId)) == mark.removed()) return;
        var threads = resolutions.findOwnedThreads(workspaceId, itemId, developerId);
        if (threads.isEmpty()) return;
        // A decision can enqueue several actions. Hold all existing rows before touching the first lane.
        var held = feedback.lockIds(
                workspaceId,
                threads.stream().map(t -> t.getFeedbackId()).distinct().toArray(UUID[]::new));
        messages.holdAll(workspaceId, resolutions.holdItemThreads(workspaceId, itemId));
        for (var thread : threads) {
            if (!held.contains(thread.getFeedbackId())) continue;
            if (resolutions.humanControlled(workspaceId, itemId, thread.getThreadRef())) continue;
            var cited = evidence.cited(workspaceId, thread.getReviewId(), thread.getFeedbackId(), thread.getPosition());
            if (evidence.standing(workspaceId, cited).allGone()) ask(workspaceId, itemId, developerId, thread);
            else withdrawUnstarted(workspaceId, itemId, thread);
        }
    }

    private void ask(
            long workspaceId, long itemId, long developerId, FeedbackThreadResolutionRepository.OwnedThread thread) {
        var now = clock.instant();
        var row = resolutions
                .lockThread(workspaceId, itemId, thread.getThreadRef())
                .orElse(null);
        if (row == null) {
            resolutions.insertFirstResolve(
                    UUID.randomUUID(), workspaceId, itemId, thread.getThreadRef(), thread.getCopyId(), now);
            row = resolutions
                    .lockThread(workspaceId, itemId, thread.getThreadRef())
                    .orElseThrow();
        }
        var stop = row.getStopReason();
        if (stop != null && stop.isFinal()) return;
        switch (messages.want(workspaceId, row.getId(), developerId, stop != null)) {
            case NEW, WAITING -> row.follow(thread.getCopyId(), now);
            case UNCHANGED -> {}
        }
    }

    private void withdrawUnstarted(
            long workspaceId, long itemId, FeedbackThreadResolutionRepository.OwnedThread thread) {
        var row = resolutions
                .lockThread(workspaceId, itemId, thread.getThreadRef())
                .orElse(null);
        if (row != null && row.getStopReason() == null && messages.withdrawUnstarted(workspaceId, row.getId()))
            row.record(null, clock.instant());
    }
}
