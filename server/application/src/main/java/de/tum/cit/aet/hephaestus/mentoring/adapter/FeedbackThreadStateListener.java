package de.tum.cit.aet.hephaestus.mentoring.adapter;

import de.tum.cit.aet.hephaestus.mentoring.feedback.thread.FeedbackThreadOwnership;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ReviewThreadChangedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A person's resolution or reopening permanently hands that owned thread to its people. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackThreadStateListener {
    private final FeedbackThreadStateRepository rows;
    private final FeedbackThreadOwnership ownership;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(ReviewThreadChangedEvent event) {
        if (ownership.own(event.workspaceId(), event.itemId(), event.threadRef(), event.resolved(), event.actor()))
            return;
        rows.protect(event.workspaceId(), event.itemId(), event.threadRef());
    }
}
