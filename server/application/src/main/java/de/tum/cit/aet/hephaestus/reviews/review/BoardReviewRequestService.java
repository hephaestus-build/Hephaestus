package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A member's request for the review of a board version that they sent (ADR 0165). The member picks the practices.
 * The capture port decides that the account is a current member and that the version is theirs; the plan of the review
 * decides that the member's AI choice allows a model.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardReviewRequestService {
    private static final ItemKind BOARD = new ItemKind(ItemKind.CAPTURED_BOARD);

    private final BoardCaptures captures;
    private final SharedWorkAiPermission sharedWorkAi;
    private final ReviewPracticeQueries practices;
    private final ItemDescriptorRegistry itemOptions;
    private final ReviewGate gate;
    private final ItemIndexService items;
    private final ReviewRepository reviews;
    private final FeedbackModeQuery feedbackModes;
    private final ReviewRequestTransactions transactions;
    private final ReviewService requests;

    /** A practice that a member can choose for a board review. */
    public record Choice(long practiceId, String name) {}

    /** The practices for a captured board that Hephaestus reviews now, in the workspace's order. */
    @Transactional(readOnly = true)
    public List<Choice> choices(long workspaceId) {
        return selectable(workspaceId).stream()
                .map(practice -> new Choice(
                        practice.id(),
                        Objects.requireNonNullElse(practice.current().name(), practice.slug())))
                .toList();
    }

    /**
     * Starts the review of the version with the chosen practices, or returns the review that the version already has
     * with their current versions. Call it outside a transaction: a review request pins its item outside one.
     *
     * @return the review id
     */
    public UUID request(PersonAct act, long workspaceId, UUID versionId, Collection<Long> practiceIds) {
        long accountId = act.requireSelf();
        // Refuses an account that is no member, and answers empty for a version that is not this member's own.
        var version = captures.version(act, workspaceId, versionId).orElseThrow(() -> refused(null));
        if (!sharedWorkAi.permitsSharedWork(workspaceId))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.BOARD_REVIEWS_OFF);
        var request = transactions.read(() -> prepare(workspaceId, accountId, version, Set.copyOf(practiceIds)));
        try {
            return requests.request(request);
        } catch (ItemCaptureException unavailable) {
            // The version expired, or its owner's data was removed, after the check.
            if (unavailable.code() == ItemCaptureCode.ITEM_REMOVED) throw refused(unavailable);
            throw unavailable;
        }
    }

    private ReviewRequest prepare(
            long workspaceId, long accountId, BoardCaptures.Captured version, Set<Long> practiceIds) {
        var chosen = selectable(workspaceId).stream()
                .filter(practice -> practiceIds.contains(practice.id()))
                .sorted(Comparator.comparingLong(PracticeFacts::id))
                .toList();
        if (chosen.isEmpty() || chosen.size() != practiceIds.size())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.PRACTICES_NOT_ELIGIBLE);
        var item = items.findSource(workspaceId, ItemKind.CAPTURED_BOARD, version.boardId())
                .orElseThrow(() -> refused(null));
        var pinned = version.versionId().toString();
        String practiceVersions = chosen.stream()
                .map(practice -> practice.id() + ":" + practice.current().id())
                .collect(Collectors.joining(","));
        long retries = reviews.countRetriableOfBoard(workspaceId, item.itemId(), pinned, accountId, practiceVersions);
        return ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(item.itemId())
                .kind(ReviewKind.ITEM)
                .version(new ItemVersion(pinned, null))
                .origin(ReviewOrigin.REQUEST)
                .requestedById(accountId)
                .requestKey(key(version.versionId(), practiceVersions, retries))
                .requestDigest(CanonicalDigest.sha256Hex(item.itemId() + ":" + accountId + ":" + practiceVersions))
                .practiceIds(chosen.stream().map(PracticeFacts::id).toList())
                .reuse(false)
                .audience(ReviewAudience.BOARD)
                .build();
    }

    /**
     * One review for each version and set of practice versions, and a new one after each review of them that failed,
     * stopped partway or was cancelled ({@code retries}).
     */
    private static UUID key(UUID versionId, String practiceVersions, long retries) {
        return UUID.nameUUIDFromBytes(
                (versionId + "/" + practiceVersions + "/" + retries).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A practice about a person's role has nobody to be about: the results of a board review name no person. Everybody
     * who opens the board reads its feedback, so a practice that gives feedback only on request or in private is not
     * offered.
     */
    private List<PracticeFacts> selectable(long workspaceId) {
        var descriptor = itemOptions.require(BOARD);
        var inUse = practices.inUseForKind(workspaceId, BOARD).stream()
                .filter(practice -> gate.selectable(practice, descriptor)
                        .filter(definition -> definition.about() == null)
                        .isPresent())
                .toList();
        var places = feedbackModes.effectivePlaces(
                workspaceId, inUse.stream().map(PracticeFacts::id).toList());
        return inUse.stream()
                .filter(practice -> places.getOrDefault(practice.id(), FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.ON_WORK))
                .toList();
    }

    /** One answer for a version that ended, an unknown one and another member's. */
    private static ReviewRequestRejected refused(@Nullable Throwable cause) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.VERSION_NOT_AVAILABLE, null, cause);
    }
}
