package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A review can judge a pull request by the issue that it closes. So an edit of the issue gives each open pull request
 * that closes it an occasion of its own. The occasion names the event of the issue, so a delivery and a sync of one edit
 * give one.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ClosedIssueEdits {
    private final ItemEventService events;
    private final ItemIndexService items;
    private final ReviewRequestTransactions transactions;

    void startClosingWork(ItemEventRecorded edit) {
        long workspace = edit.workspaceId();
        var closing = transactions.readOfWorkspace(workspace, () -> events.openWorkClosing(workspace, edit.eventId()));
        for (long item : closing) transactions.writeOfWorkspace(workspace, () -> record(edit, item));
    }

    private boolean record(ItemEventRecorded edit, long item) {
        if (items.lockIfPresent(edit.workspaceId(), item).isEmpty()) return false;
        try {
            items.recordObservation(new ProviderOccasion(
                    items.lock(edit.workspaceId(), item),
                    EventType.CLOSED_ISSUE_EDITED,
                    null,
                    null,
                    FoundBy.SCHEDULE,
                    null,
                    "closed-issue:" + edit.eventId(),
                    null));
            return true;
        } catch (ItemCaptureException unavailable) {
            // Nobody can read this pull request now, so no review of it can start.
            return false;
        }
    }
}
