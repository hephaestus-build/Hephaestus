package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.RemovalGuardState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewScanStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExcludedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanExecutionSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanListedItem;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ScanFiles;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewScanStoreService implements ReviewScanStore {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final ReuseCandidateQuery reuseCandidates;
    private final ReviewAssignmentQuery assignments;
    private final ResultRepository results;
    private final ItemIndexService writer;
    private final ScanFiles files;
    private final Clock clock;
    private final ReviewSnapshotQueryService snapshots;
    private final ReviewRuntimeQuery runtime;
    private final ReviewItemCustody custodies;

    @Override
    @Transactional(readOnly = true)
    public List<ActiveScan> active(int limit) {
        limit(limit);
        return reviews.activeScans(PageRequest.of(0, limit)).stream()
                .map(row -> new ActiveScan(row.getWorkspaceId(), row.getReviewId()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ScanExecutionSnapshot lock(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getKind() != ReviewKind.SCAN) throw new IllegalArgumentException("Select a scan review.");
        return snapshot(review);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReviewAssignmentSnapshot> pending(long workspaceId, UUID reviewId, int limit) {
        limit(limit);
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getKind() != ReviewKind.SCAN) throw new IllegalArgumentException("Select a scan review.");
        if (review.getStatus().isTerminal() || review.isCancelRequested()) return List.of();
        var activeJobs = runtime.activeJobIds(workspaceId, reviewId);
        return items.pending(workspaceId, reviewId, activeJobs.toArray(UUID[]::new), PageRequest.of(0, limit)).stream()
                .map(row -> new ReviewAssignmentId(reviewId, row.getPracticeId(), row.getItemId()))
                .map(id -> assignments
                        .find(workspaceId, id)
                        .orElseThrow(() -> new IllegalStateException("The pending assignment has no frozen proof.")))
                .toList();
    }

    private ScanExecutionSnapshot snapshot(Review review) {
        var counts = items.stateCounts(review.getWorkspaceId(), review.getId());
        var listedPractices =
                practices
                        .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(review.getWorkspaceId(), review.getId())
                        .stream()
                        .filter(p -> p.getItemsListed() != null)
                        .map(p -> p.getPracticeId())
                        .collect(Collectors.toUnmodifiableSet());
        return new ScanExecutionSnapshot(
                snapshots
                        .findAlsoRemoved(review.getWorkspaceId(), review.getId())
                        .orElseThrow(),
                review.getStatus(),
                Objects.requireNonNull(review.getBudgetUsd(), "A scan must have a budget."),
                review.getCreatedAt(),
                review.isCancelRequested(),
                writer.find(review.getWorkspaceId(), review.getItemId())
                        .map(ItemIndexService.IndexedItem::removed)
                        .orElse(true),
                review.getInventoryReceipt() != null,
                review.inventoryComplete(),
                listedPractices,
                counts.getListed(),
                counts.getJudged(),
                counts.getReused(),
                counts.getWithheld());
    }

    private static void limit(int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Use a scan limit from 1 to 1000.");
    }

    @Override
    @Transactional
    public void inventory(long workspaceId, UUID reviewId, List<Long> presentItemIds, boolean complete) {
        var review = active(workspaceId, reviewId);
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

    @Override
    @Transactional
    public void exclusions(long workspaceId, UUID reviewId, List<ScanExcludedItem> exclusions) {
        var review = active(workspaceId, reviewId);
        var inventory = review.getInventoryReceipt();
        if (inventory == null) throw new IllegalStateException("Capture the inventory before its exclusions.");
        var recorded = JsonNodeFactory.instance.arrayNode();
        for (var excluded : exclusions) {
            var item = excluded.item();
            if (item.workspaceId() != workspaceId
                    || !Long.valueOf(review.getItemId()).equals(item.parentId())
                    || !item.kind().value().equals("scm.file")
                    || excluded.sizeBytes() < 0)
                throw new IllegalArgumentException("The exclusion is outside the pinned repository inventory.");
            recorded.addObject()
                    .put("itemId", Long.toString(item.itemId()))
                    .put("path", Objects.requireNonNull(item.path()))
                    .put("reason", excluded.reason().name())
                    .put("sizeBytes", excluded.sizeBytes());
        }
        if (inventory.has("exclusions") && !inventory.path("exclusions").equals(recorded))
            throw new IllegalStateException("Recorded exclusions cannot change.");
        var receipt = (ObjectNode) inventory.deepCopy();
        receipt.set("exclusions", recorded);
        review.setInventoryReceipt(receipt);
    }

    @Override
    @Transactional
    public void list(long workspaceId, UUID reviewId, long practiceId, List<ScanListedItem> members, boolean complete) {
        var review = active(workspaceId, reviewId);
        if (review.getInventoryReceipt() == null)
            throw new IllegalStateException("Capture the full inventory before practice selection.");
        var practice = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(workspaceId, reviewId, practiceId)
                .orElseThrow();
        if (Boolean.TRUE.equals(practice.getListingComplete()))
            throw new IllegalStateException("A completed listing is immutable.");
        if (members.stream().map(m -> m.item().itemId()).distinct().count() != members.size())
            throw new IllegalArgumentException("A listing contains duplicate files.");
        if (!practice.checksMembers()) throw new IllegalArgumentException("Only a member practice lists files.");
        var kind = snapshots.scanItemKind(workspaceId, practice);
        // A practice that planning withheld still lists its files, each with its reason. A listing without them would
        // read as a practice that has no file to review.
        var withheld = practice.getStatus() == ReviewPracticeStatus.WITHHELD ? practice.getReason() : null;
        var indexed = writer.findAll(
                workspaceId, members.stream().map(m -> m.item().itemId()).toList());
        for (var member : members.stream()
                .sorted(Comparator.comparingLong(m -> m.item().itemId()))
                .toList()) {
            if (member.item().workspaceId() != workspaceId
                    || !member.item().kind().value().equals("scm.file")
                    || !member.item().equals(indexed.get(member.item().itemId()))
                    || !Long.valueOf(review.getItemId()).equals(member.item().parentId())
                    || !member.item().kind().value().equals(kind))
                throw new IllegalArgumentException("The listed file belongs to another repository.");
            var existing = items.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                    workspaceId, reviewId, practiceId, member.item().itemId());
            if (existing.isPresent()) {
                if (!member.version().value().equals(existing.orElseThrow().getItemVersion()))
                    throw new IllegalArgumentException("A listed version cannot change.");
                continue;
            }
            items.save(ReviewItem.builder()
                    .workspaceId(workspaceId)
                    .reviewId(reviewId)
                    .practiceId(practiceId)
                    .itemId(member.item().itemId())
                    .itemKind(member.item().kind().value())
                    .itemPath(member.item().path())
                    .itemVersion(member.version().value())
                    .state(withheld == null ? ReviewItemState.LISTED : ReviewItemState.WITHHELD)
                    .reason(withheld)
                    .detail(JsonNodeFactory.instance.objectNode().putNull("developerId"))
                    .build());
        }
        practice.setItemsListed(
                Math.toIntExact(items.countByWorkspaceIdAndReviewIdAndPracticeId(workspaceId, reviewId, practiceId)));
        practice.setListingComplete(complete);
        if (withheld == null && complete && Integer.valueOf(0).equals(practice.getItemsListed())) practice.finish();
    }

    @Override
    @Transactional
    public Optional<UUID> reuse(long workspaceId, ReviewAssignmentId id) {
        var review = active(workspaceId, id.reviewId());
        var member = items.lockAssignment(workspaceId, id.reviewId(), id.practiceId(), id.itemId())
                .orElseThrow();
        if (member.getState() == ReviewItemState.REUSED) return Optional.ofNullable(member.getResultId());
        if (member.getState() != ReviewItemState.LISTED || member.getJobId() != null) return Optional.empty();
        var detail = member.getDetail() == null
                ? JsonNodeFactory.instance.objectNode()
                : (ObjectNode) member.getDetail().deepCopy();
        if (detail.path("reuseAttempted").asBoolean()) return Optional.empty();
        detail.put("reuseAttempted", true);
        member.setDetail(detail);
        if (!review.getChecks().path("reuse").asBoolean(true)) return Optional.empty();
        var candidate = reuseCandidates.find(workspaceId, id);
        if (candidate.isEmpty()) return Optional.empty();
        var result = candidate.orElseThrow().result();
        var captured = candidate.orElseThrow().custody();
        custodies.record(member, detail, captured);
        member.setDetail(detail);
        member.reuse(result.getId());
        return Optional.of(result.getId());
    }

    private Review active(long workspaceId, UUID reviewId) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getKind() != ReviewKind.SCAN || review.getStatus().isTerminal() || review.isCancelRequested())
            throw new IllegalStateException("This scan no longer accepts work.");
        return review;
    }
}
