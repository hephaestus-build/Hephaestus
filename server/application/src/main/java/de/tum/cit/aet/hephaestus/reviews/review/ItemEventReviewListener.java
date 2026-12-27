package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventOffered;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** Preserve both publication addresses across upgrades. The worker reads the source only after commit. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ItemEventReviewListener {
    private final OwnerScope owners;
    private final ReviewOccasions decisions;
    private final ItemIndexService items;
    private final ReviewOccasionRepository occasions;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;

    @ApplicationModuleListener
    public void on(ItemEventRecorded recorded) {
        recover(recorded);
    }

    void recover(ItemEventRecorded recorded) {
        if (items.lockIfPresent(recorded.workspaceId(), recorded.itemId()).isPresent() && decisions.record(recorded))
            enqueue(recorded);
    }

    /** The sweep already stored a retry time. If this offer is lost, the next sweep will try again. */
    @Async
    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onOffered(ItemEventOffered offered) {
        offer(new ItemEventRecorded(offered.workspaceId(), offered.eventId(), offered.itemId()));
    }

    void offer(ItemEventRecorded recorded) {
        long workspace = recorded.workspaceId();
        if (items.lockIfPresent(workspace, recorded.itemId()).isEmpty()) return;
        enqueue(recorded);
    }

    private void enqueue(ItemEventRecorded recorded) {
        long workspace = recorded.workspaceId();
        owners.ofWorkspaceJob(workspace);
        var wake = UUID.randomUUID();
        if (occasions.offer(workspace, recorded.itemId(), recorded.eventId(), wake, clock.instant()) == 1)
            publisher.publishEvent(new ReviewWakeEvent(workspace, recorded.itemId(), recorded.eventId(), wake));
    }

    @ApplicationModuleListener
    public void on(ItemSourceObserved observed) {
        long workspace = observed.workspaceId();
        if (items.lockIfPresent(workspace, observed.itemId()).isEmpty()) return;
        owners.ofWorkspaceJob(workspace);
        var wake = UUID.randomUUID();
        if (occasions.observe(workspace, observed.itemId(), wake, clock.instant()) == 1)
            publisher.publishEvent(new ReviewWakeEvent(workspace, observed.itemId(), null, wake));
    }
}
