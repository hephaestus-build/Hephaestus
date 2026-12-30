package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** Preserve the publication address across upgrades. The worker reads the source only after commit. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ItemEventReviewListener {
    private final ReviewOccasions decisions;
    private final ItemIndexService items;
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
}
