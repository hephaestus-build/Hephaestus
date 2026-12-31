package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewthread;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.spi.ReviewThreadChangedEvent;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Announces a resolved or reopened thread to each workspace that indexes its work, in the transaction of the change. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewThreadStateListener {
    private final ReviewThreadStateRepository rows;
    private final ApplicationEventPublisher events;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(ScmDomainEvent.ReviewThreadEvent event) {
        boolean resolved = event instanceof ScmDomainEvent.ReviewThreadResolved;
        for (var thread : rows.find(event.thread().id(), event.context().actorUserId())) {
            Long changedBy = ReviewThreadStates.changedBy(resolved, thread.getSender(), thread.getResolvedBy());
            events.publishEvent(new ReviewThreadChangedEvent(
                    thread.getWorkspaceId(), thread.getItemId(), thread.getThreadRef(), resolved, text(changedBy)));
        }
    }

    private static @Nullable String text(@Nullable Long id) {
        return id == null ? null : Long.toString(id);
    }
}
