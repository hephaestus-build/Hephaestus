package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.contract.Messages;
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackThreadStateRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells Hephaestus's own thread change from a person's. The provider's actor decides first: an event is Hephaestus's
 * own only when its actor is the account that writes the thread's open ask, and that ask is for the state the event
 * reports. An event without an actor is a person's. So a person who resolves a thread while Hephaestus's resolve is
 * still pending takes the thread over, and Hephaestus never reopens it.
 */
@Slf4j
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackThreadOwnership {
    private final FeedbackThreadResolutionRepository resolutions;
    private final FeedbackThreadMeters meters;
    private final FeedbackThreadStateRepository states;
    private final ItemIndexService itemLocks;
    private final Clock clock;
    private final Messages.Threads messages;

    /** True when the change is Hephaestus's own. Otherwise Hephaestus stops changing the thread for good. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean own(long workspaceId, long itemId, String threadRef, boolean resolved, @Nullable String actor) {
        // The item first, as the decision and the seal lock it, so the two never wait on each other in reverse.
        itemLocks.lock(workspaceId, itemId);
        states.hold(workspaceId, itemId, threadRef);
        var row = resolutions.lockThread(workspaceId, itemId, threadRef).orElse(null);
        if (row == null || row.getStopReason() != null) return false;
        var event = messages.attribute(workspaceId, row.getId(), resolved, actor);
        if (event.ours()) return true;
        // It fails toward people: if the writing account and the event's actor never match, every own change would
        // read as a person's and Hephaestus would stop. Count it, so a mismatch shows before it silences the feature.
        if (event.mismatchProvider() != null) {
            meters.actorMismatch(IntegrationKind.valueOf(event.mismatchProvider()));
            log.warn(
                    "Thread event resembles Hephaestus's own write but names another actor: workspaceId={}, provider={}, eventActor={}",
                    workspaceId,
                    event.mismatchProvider(),
                    actor == null ? "none" : "other");
        }
        meters.record(event.resolved(), FeedbackThreadStopReason.HUMAN_CONTROLLED);
        row.record(FeedbackThreadStopReason.HUMAN_CONTROLLED, clock.instant());
        return false;
    }
}
