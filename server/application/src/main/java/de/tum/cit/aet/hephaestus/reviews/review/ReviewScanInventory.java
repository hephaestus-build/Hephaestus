package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.RemovalGuardState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ScanFiles;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewScanInventory {
    private final ScanFiles files;
    private final ItemIndexService writer;
    private final ResultRepository results;
    private final Clock clock;

    void record(Review review, List<Long> presentItemIds, boolean complete) {
        long workspaceId = review.getWorkspaceId();
        var present = Set.copyOf(presentItemIds);
        var previous = files.lockPreviousFiles(workspaceId, review.getItemId(), review.getCreatedAt());
        if (!present.isEmpty()) {
            var count = files.countSelectedFiles(workspaceId, review.getItemId(), present);
            if (count != present.size())
                throw new IllegalArgumentException("The inventory contains another repository's item.");
        }
        var missing = previous.stream().filter(id -> !present.contains(id)).toList();
        var guard = !complete
                ? RemovalGuardState.INCOMPLETE_LISTING
                : missing.isEmpty()
                        ? RemovalGuardState.NOT_NEEDED
                        : missing.size() * 5L >= previous.size()
                                ? RemovalGuardState.SUSPECT_LISTING
                                : RemovalGuardState.APPLIED;
        var receipt = JsonNodeFactory.instance
                .objectNode()
                .put("complete", complete)
                .put("files", present.size())
                .put("previousFiles", previous.size())
                .put("wouldRemove", missing.size())
                .put("removalGuard", guard.name());
        review.setInventoryReceipt(receipt);
        if (complete) for (var id : present.stream().sorted().toList()) writer.restore(workspaceId, id);
        if (guard == RemovalGuardState.APPLIED) {
            for (var id : missing) writer.remove(workspaceId, id, clock.instant());
            // The results of all the items in one statement: item by item, they come in no id order.
            results.lockOpenInIdOrder(workspaceId, missing.toArray(Long[]::new));
            for (var id : missing) results.endCurrent(workspaceId, id, ResultEndReason.REMOVED, clock.instant());
        }
    }
}
