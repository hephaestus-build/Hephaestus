package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewServiceImpl implements ReviewService {
    /** An erasure mostly ends within seconds. Between two tries the request waits with no transaction and no lock. */
    private static final RetryPolicy ERASURE_WAIT = RetryPolicy.builder()
            .maxRetries(3)
            .delay(Duration.ofMillis(500))
            .multiplier(2)
            .predicate(failure -> failure instanceof ReviewRequestRejected rejected
                    && rejected.reason() == ReviewRequestRejected.Reason.ERASURE_RUNNING)
            .build();

    private final ReviewStart starts;
    private final ReviewSnapshotQueryService snapshots;
    private final WorkspaceQueries workspaces;
    private final ProductItemQuery items;
    private final ReviewRequestTransactions transactions;
    private final ReviewPlanner planner;
    private final ReviewReadinessEdge readinessEdge;
    private final ReviewSourceReads sourceReads;
    private final ReviewRequestAdmission requestAdmission;
    private final ReviewRecorder recorder;
    private final ReviewTermination termination;
    private final ReviewOccasions events;

    /**
     * Admits the request without a lock. Then it pins the item, judges the item's results, reads the sources that the
     * plan queues and asks the source for a hold, with no transaction, since each can fetch from the provider. It records
     * the review under the workspace lock, which admits and plans the request again. A replay returns its review without a pin.
     *
     * <p>That last step also shares the workspace's context fence, which every erasure of reviewed work holds. The
     * erasure thus sees the review, or the review reads what the erasure left and is refused.
     */
    @Override
    public UUID request(ReviewRequest request) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A review request runs only outside a database transaction");
        validate(request);
        return switch (transactions.read(() -> requestAdmission.admit(request, workspace(request)))) {
            case ReviewRequestAdmission.Admission.Replay replay -> replayed(request, replay.reviewId());
            case ReviewRequestAdmission.Admission.Admitted admitted -> {
                var pinned = pin(request, admitted.item());
                var unlocked = unlockedRead(request, admitted, pinned);
                requireNoHold(request, pinned);
                yield new RetryTemplate(ERASURE_WAIT)
                        .invoke(() -> transactions.writeOfWorkspace(request.workspaceId(), () -> {
                            if (!transactions.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
                            var workspace = lockWorkspace(request.workspaceId()).orElseThrow();
                            shareContext(request.workspaceId());
                            if (request.eventId() != null)
                                transactions.lockItem(request.workspaceId(), request.itemId());
                            return switch (requestAdmission.admit(request, workspace)) {
                                case ReviewRequestAdmission.Admission.Replay replay -> {
                                    settleReplayed(request);
                                    yield replay.reviewId();
                                }
                                case ReviewRequestAdmission.Admission.Admitted locked -> {
                                    requireClaim(request);
                                    requirePinnedVersion(request, pinned);
                                    requireSource(request, locked.item(), pinned);
                                    var reviewId = recorder.record(
                                            request,
                                            workspace,
                                            pinned,
                                            locked.checkBudget(planner.plan(
                                                    request, workspace, locked.item(), pinned, unlocked.currentness())),
                                            unlocked);
                                    settleRecorded(request);
                                    yield reviewId;
                                }
                            };
                        }));
            }
        };
    }

    /**
     * An erasure can hold the workspace row for longer than one lock wait. The timeout then is the same refusal as a held
     * fence, so the request is tried again, and each caller treats what is left as it treats a running erasure.
     */
    private Optional<ReviewWorkspace> lockWorkspace(long workspaceId) {
        try {
            return workspaces.findByIdForUpdate(workspaceId);
        } catch (PessimisticLockingFailureException busy) {
            throw erasureRunning(busy);
        }
    }

    private static ReviewRequestRejected erasureRunning(@Nullable Throwable cause) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ERASURE_RUNNING,
                "The workspace is being updated. Ask for the review again in a minute.",
                null,
                cause);
    }

    /**
     * Never waits for the fence: the caller holds the workspace row, and an erasure can write that row after it took
     * the fence.
     */
    private void shareContext(long workspaceId) {
        if (!transactions.tryShareContext(workspaceId)) throw erasureRunning(null);
    }

    /**
     * The review's own transaction decides its window ({@link OccasionSettlement.Outcome#RECORDED}), so no other
     * offer, replay or expiry comes between the review and its occasions. The reaper expires only an open occasion,
     * and this update requires the newest one still open, so whichever of the two commits first wins.
     */
    private void settleRecorded(ReviewRequest request) {
        requireClaim(request);
        var eventId = request.eventId();
        if (eventId == null) return;
        var window = new HashSet<>(request.coalesced());
        window.add(eventId);
        var open = events.lockOpen(request.workspaceId(), request.itemId(), window);
        var ids = open.stream().map(ReviewOccasions.Open::id).collect(Collectors.toSet());
        if (!ids.contains(eventId))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The occasion was already decided.");
        // An older occasion that the reaper or another offer decided since the window was read no longer selects. The
        // selection is stale, so nothing is recorded and the occasion is offered again.
        if (!ids.containsAll(request.coalesced()))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.PRACTICES_CHANGED,
                    "An occasion of the window was decided while its review was recorded.");
        for (var waiting : open) {
            boolean newest = waiting.id().equals(eventId);
            settle(request, waiting, newest, OccasionSettlement.Outcome.RECORDED);
        }
    }

    private UUID replayed(ReviewRequest request, UUID reviewId) {
        if (request.eventId() == null) return reviewId;
        return transactions.write(() -> {
            if (workspaces.findByIdForUpdate(request.workspaceId()).isEmpty())
                throw new IllegalStateException("The review's workspace no longer exists");
            transactions.lockItem(request.workspaceId(), request.itemId());
            settleReplayed(request);
            return reviewId;
        });
    }

    /**
     * A replayed review's own occasion starts from the review's stored link, such as one whose settlement an earlier
     * release did not commit. An older occasion stays eligible.
     */
    private void settleReplayed(ReviewRequest request) {
        requireClaim(request);
        var eventId = request.eventId();
        if (eventId == null) return;
        for (var waiting : events.open(request.workspaceId(), request.itemId()))
            if (waiting.id().equals(eventId)) settle(request, waiting, true, OccasionSettlement.Outcome.REPLAYED);
    }

    private void settle(
            ReviewRequest request, ReviewOccasions.Open waiting, boolean newest, OccasionSettlement.Outcome outcome) {
        var role = newest ? OccasionSettlement.Role.NEWEST : OccasionSettlement.Role.OLDER;
        if (OccasionSettlement.next(waiting.state(), role, outcome, null).orElse(null)
                        instanceof OccasionSettlement.Next.Decide decide
                && !events.decide(
                        request.workspaceId(), waiting.id(), waiting.state(), decide.state(), decide.reason()))
            throw new ReviewRequestRejected(
                    newest
                            ? ReviewRequestRejected.Reason.REQUEST_CONFLICT
                            : ReviewRequestRejected.Reason.PRACTICES_CHANGED,
                    "The occasion was decided while its review was recorded.");
    }

    /**
     * The pin ran before the lock, so a newer version of the work may have arrived since, and its event review may
     * already measure it. Under the lock the stored version must still be the pinned one. An event review pins its
     * occasion's version, which {@link ReviewPlanner#plan} checks against the occasion.
     */
    private void requirePinnedVersion(ReviewRequest request, ItemSnapshot pinned) {
        var event = occasion(request);
        if (event != null) {
            if (!events.undated(request.workspaceId(), event)) return;
            var version = pinned.version().value();
            if (!(items.currentWorkVersion(request.workspaceId(), request.itemId())
                            instanceof ProductItemQuery.CurrentWorkVersion.Known current)
                    || !current.value().equals(version))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The observed revision is no longer current.");
            if (events.reviewed(request.workspaceId(), request.itemId(), version))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        "This revision already has a review.",
                        ReviewRequestReason.CONCURRENT_DUPLICATE);
            return;
        }
        if (!request.kind().checksOneItem()) return;
        if (items.currentWorkVersion(request.workspaceId(), request.itemId())
                        instanceof ProductItemQuery.CurrentWorkVersion.Known current
                && !current.value().equals(pinned.version().value())) throw versionChanged(null);
    }

    private void requireClaim(ReviewRequest request) {
        if (occasion(request) == null) return;
        var claim = request.claim();
        if (claim == null)
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The review occasion has no claim.");
        if (claim.observation()
                || (!claim.id().equals(request.eventId())
                        && !request.coalesced().contains(claim.id()))
                || !events.owns(request.workspaceId(), request.itemId(), claim))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.PRACTICES_CHANGED, "The review occasion claim expired.");
    }

    private static ReviewRequestRejected versionChanged(@Nullable Throwable cause) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.VERSION_CHANGED,
                "The work changed while the review was requested. Ask for the review again.",
                null,
                cause);
    }

    /**
     * The first pin ran without the fence, so an erasure may have removed the source since. The item of a thread or a
     * document stays then, so the pin reads the source again. It reads only what is stored: a trial of a repository asks for the
     * commit that the first pin fetched. A scan does not ask this: its plan, also under the lock, asks for the active
     * connection of the repository instead ({@link PracticeReviewCoverageService#admitsRepositoryItem}).
     *
     * <p>A delivery stores a newer version without the workspace lock, so it can still arrive after
     * {@link #requirePinnedVersion}. The listener settles that for an event review.
     */
    private void requireSource(ReviewRequest request, ItemRef item, ItemSnapshot pinned) {
        if (!request.kind().checksOneItem()) return;
        try {
            if (items.isScanScope(item.kind())) items.pin(item, pinned.version());
            else pin(request, item);
        } catch (ItemCaptureException unavailable) {
            if (occasion(request) == null && unavailable.code() == ItemCaptureCode.VERSION_UNAVAILABLE)
                throw versionChanged(unavailable);
            throw unavailable;
        }
    }

    private ReviewWorkspace workspace(ReviewRequest request) {
        return workspaces.findById(request.workspaceId()).orElseThrow();
    }

    private ItemSnapshot pin(ReviewRequest request, ItemRef ref) {
        // An event review keeps the occasion's own version, state and roles once its source retained them. Every
        // decision after the pin still reads the workspace, its members and their choices as they are now.
        var occasion = occasion(request);
        var requestedVersion = request.version();
        try {
            return occasion != null && requestedVersion != null
                    ? items.pinOccasion(ref, requestedVersion, occasion)
                    : items.pin(ref, requestedVersion);
        } catch (ItemCaptureException unavailable) {
            // A request refused for missing occasion evidence. The listener settles the other capture codes
            // (ReviewOccasionWorker.settlement).
            if (unavailable.code() != ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE) throw unavailable;
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.OCCASION_EVIDENCE_UNAVAILABLE,
                    ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE,
                    unavailable);
        }
    }

    /** After the plan, so that a refusal of the request itself comes before a wait that can pass. */
    private void requireNoHold(ReviewRequest request, ItemSnapshot pinned) {
        if (!request.kind().checksOneItem()) return;
        items.hold(pinned, occasion(request)).ifPresent(reason -> {
            throw ReviewRequestRejected.held(reason);
        });
    }

    private ReviewSourceReads.UnlockedRead unlockedRead(
            ReviewRequest request, ReviewRequestAdmission.Admission.Admitted admitted, ItemSnapshot pinned) {
        if (!request.kind().checksOneItem()) return ReviewSourceReads.UnlockedRead.NONE;
        var currentness = readinessEdge.currentness(request, pinned);
        var kinds = transactions.read(() -> sourceReads.readKinds(
                pinned,
                admitted.checkBudget(planner.plan(request, workspace(request), admitted.item(), pinned, currentness))
                        .gatedDefinitions()));
        var submittedVersion = pinned.item().kind().isCapturedWork() ? pinned.version() : null;
        return new ReviewSourceReads.UnlockedRead(
                currentness,
                kinds,
                items.read(pinned.item(), kinds, occasion(request), submittedVersion)
                        .fingerprints());
    }

    static @Nullable UUID occasion(ReviewRequest request) {
        return request.origin() == ReviewOrigin.EVENT ? request.eventId() : null;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ReviewSnapshot> find(long workspaceId, UUID reviewId) {
        return snapshots.find(workspaceId, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<KindAndOrigin> kindAndOrigin(long workspaceId, UUID reviewId) {
        return snapshots.kindAndOrigin(workspaceId, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<PinnedPractice>> findPinned(long workspaceId, Collection<UUID> reviewIds) {
        return snapshots.findPinned(workspaceId, reviewIds);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean requestedByComment(long workspaceId, UUID reviewId, long itemId) {
        return snapshots.requestedByComment(workspaceId, reviewId, itemId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AudienceFacts> audienceFacts(long workspaceId, UUID reviewId) {
        return snapshots.audienceFacts(workspaceId, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BigDecimal> budgetUsd(long workspaceId, UUID reviewId) {
        return snapshots.budgetUsd(workspaceId, reviewId);
    }

    @Override
    @Transactional
    public boolean start(long workspaceId, UUID reviewId) {
        return starts.start(workspaceId, reviewId);
    }

    @Override
    @Transactional
    public void complete(long workspaceId, UUID reviewId, ReviewCompletion completion) {
        termination.complete(workspaceId, reviewId, completion);
    }

    @Override
    @Transactional
    public boolean cancel(long workspaceId, UUID reviewId) {
        return termination.cancel(workspaceId, reviewId);
    }

    private static void validate(ReviewRequest r) {
        if (r.workspaceId() <= 0
                || r.itemId() <= 0
                || r.practiceIds().stream().distinct().count()
                        != r.practiceIds().size())
            throw new InvalidInputException("Use positive item ids and distinct practices.");
        if ((r.origin() == ReviewOrigin.EVENT && r.eventId() == null)
                || ((r.origin() == ReviewOrigin.REQUEST || r.origin() == ReviewOrigin.TRIAL)
                        && r.requestedById() == null)
                || (r.kind() == ReviewKind.TRIAL) != (r.origin() == ReviewOrigin.TRIAL)
                || (r.kind() == ReviewKind.TRIAL
                        && (r.practiceIds().size() != 1
                                || r.requestKey() == null
                                || r.requestDigest() == null
                                || r.commentAnswer() != null))
                || (r.origin() != ReviewOrigin.TRIAL && r.practiceVersionId() != null)
                || ((r.origin() == ReviewOrigin.SCHEDULE || r.origin() == ReviewOrigin.BACKFILL)
                        && r.batchId() == null))
            throw new IllegalArgumentException("The review origin requires its recorded link.");
        if (r.kind() == ReviewKind.SCAN
                && r.origin() == ReviewOrigin.REQUEST
                && (r.requestKey() == null || r.requestDigest() == null))
            throw new IllegalArgumentException("A scan requires its request key and digest.");
    }
}
