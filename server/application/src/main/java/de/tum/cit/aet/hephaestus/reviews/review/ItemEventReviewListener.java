package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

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
    private final ReviewRequestTransactions transactions;
    private final ReviewDue due;
    private final ReviewStarts starts;
    private final Clock clock;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemEventRecorded recorded) {
        recover(recorded);
    }

    void recover(ItemEventRecorded recorded) {
        long workspace = recorded.workspaceId();
        long item = recorded.itemId();
        if (transactions.write(() -> items.lockIfPresent(workspace, item).isPresent() && decisions.record(recorded)))
            due.run(workspace, item, recorded.eventId(), clock.instant(), starts.enabled(), Instant.EPOCH);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemSourceObserved observed) {
        long workspace = observed.workspaceId();
        long item = observed.itemId();
        var id = transactions.write(() -> {
            if (items.lockIfPresent(workspace, item).isEmpty()) return null;
            owners.ofWorkspaceJob(workspace);
            return occasions.observe(workspace, item, UUID.randomUUID(), clock.instant());
        });
        if (id != null) due.run(workspace, item, id, clock.instant(), starts.enabled(), Instant.EPOCH);
    }
}
