package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasions;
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
    private final ClosedIssueEdits closedIssues;
    private final ReviewRequestTransactions transactions;
    private final ReviewDue due;
    private final ReviewStarts starts;
    private final ReviewOccasionAttempts attempts;
    private final Clock clock;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemEventRecorded recorded) {
        closedIssues.startClosingWork(recorded);
        if (!store(recorded)) return;
        try {
            claim(recorded);
        } catch (RuntimeException failure) {
            // The stored occasion stays due, and ReviewOccasionPass claims it again. The publication has done its work.
            attempts.failed(recorded.workspaceId(), recorded.eventId(), failure);
        }
    }

    void recover(ItemEventRecorded recorded) {
        closedIssues.startClosingWork(recorded);
        if (store(recorded)) claim(recorded);
    }

    private boolean store(ItemEventRecorded recorded) {
        return transactions.writeOfWorkspace(
                recorded.workspaceId(),
                () -> items.lockIfPresent(recorded.workspaceId(), recorded.itemId())
                                .isPresent()
                        && decisions.record(recorded));
    }

    private void claim(ItemEventRecorded recorded) {
        due.run(
                recorded.workspaceId(),
                recorded.itemId(),
                recorded.eventId(),
                clock.instant(),
                starts.enabled(),
                Instant.EPOCH);
    }
}
