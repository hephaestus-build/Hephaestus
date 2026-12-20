package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The walk that leads each practice-page feedback to the copy on the work that its card reads (CARD-COMMANDS § 11 G4
 * and G6), and which card reads each copy. Each copy has one set of controls: the copy row decides which card has them.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackCopyWalk {

    /** Newest first, as the practice page lists its cards. */
    private static final Comparator<Feedback> NEWEST_FIRST = Comparator.comparing(Feedback::getCreatedAt)
            .thenComparing(row -> row.getId().toString())
            .reversed();

    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final ItemDescriptorRegistry catalog;

    /** Whether the work takes a copy: a chat thread or a document has no copy on the work, so no card reads one. */
    boolean takesCopy(ItemKind kind) {
        return catalog.descriptorFor(kind)
                .map(descriptor -> descriptor.copyCapabilities().contains(CopyCapability.SUMMARY)
                        || descriptor.copyCapabilities().contains(CopyCapability.LINE_NOTE))
                .orElse(false);
    }

    /**
     * Which practice-page feedback of {@code pages} reads the copy of its row, and which current feedback leaves it to the
     * cards of a later review. {@code rowOf} names the row of each page, by the page's ID. One copy has one set of
     * controls (CARD-COMMANDS § 2):
     *
     * <ul>
     *   <li>Current feedback of the review whose copy it is reads it, and every card of that review shares it.
     *   <li>Without current feedback of the copy's review, the newest review among the current feedback reads it.
     *   <li>An admin's withdrawal takes a card's copy controls away, so withdrawn current feedback ({@code withdrawn})
     *       counts for this choice only when all current feedback of the copy is withdrawn.
     *   <li>Every other current feedback reads none ({@code updatedLater}). Unless it is withdrawn, its review is older
     *       than the one that reads the copy, as the walk only goes to newer rows. A withdrawn card shows no copy.
     *   <li>A copy that no current feedback reads goes to the newest replaced feedback that reaches it, so a replacement
     *       on other work leaves the copy on the first work one card. Replaced feedback that reaches a copy that another
     *       card reads reads none.
     * </ul>
     */
    static Readers readers(Collection<Feedback> pages, Map<UUID, Feedback> rowOf, Set<UUID> withdrawn) {
        var reading = new HashSet<UUID>();
        var updatedLater = new HashSet<UUID>();
        var currentByRow = new HashMap<UUID, List<Feedback>>();
        for (var page : pages) {
            if (page.getState() == FeedbackState.REPLACED) continue;
            var row = rowOf.get(page.getId());
            if (row == null) reading.add(page.getId());
            else
                currentByRow
                        .computeIfAbsent(row.getId(), _ -> new ArrayList<>())
                        .add(page);
        }
        currentByRow.values().forEach(current -> {
            var copyReview = Objects.requireNonNull(rowOf.get(current.getFirst().getId()))
                    .getReviewId();
            var shown = current.stream()
                    .filter(page -> !withdrawn.contains(page.getId()))
                    .toList();
            var candidates = shown.isEmpty() ? current : shown;
            var owner = candidates.stream().anyMatch(page -> Objects.equals(page.getReviewId(), copyReview))
                    ? copyReview
                    : candidates.stream().min(NEWEST_FIRST).orElseThrow().getReviewId();
            current.forEach(
                    page -> (Objects.equals(page.getReviewId(), owner) ? reading : updatedLater).add(page.getId()));
        });
        pages.stream()
                .filter(page -> page.getState() == FeedbackState.REPLACED && rowOf.containsKey(page.getId()))
                .collect(Collectors.groupingBy(
                        page -> Objects.requireNonNull(rowOf.get(page.getId())).getId()))
                .entrySet()
                .stream()
                .filter(copy -> !currentByRow.containsKey(copy.getKey()))
                .map(Map.Entry::getValue)
                .forEach(replaced ->
                        replaced.stream().min(NEWEST_FIRST).ifPresent(newest -> reading.add(newest.getId())));
        return new Readers(Set.copyOf(reading), Set.copyOf(updatedLater));
    }

    /**
     * The practice-page feedback that reads the copy of its row, and the current feedback whose copy a later review's card
     * reads.
     */
    record Readers(Set<UUID> reading, Set<UUID> updatedLater) {}

    /** Each review's on-work feedback: its composed copy, or the one that composition withheld under its own ID. */
    Map<UUID, Feedback> onWork(long workspaceId, List<UUID> reviewIds, long developerId) {
        var composedIds = reviewIds.stream()
                .collect(Collectors.toMap(
                        Function.identity(), review -> FeedbackIds.onWork(workspaceId, review, developerId)));
        var composed = feedback.findByWorkspaceIdAndIdIn(workspaceId, composedIds.values()).stream()
                .collect(Collectors.toMap(Feedback::getId, Function.identity()));
        var onWork = new HashMap<UUID, Feedback>();
        composedIds.forEach((review, id) -> {
            var row = composed.get(id);
            if (row != null) onWork.put(review, row);
        });
        var others =
                reviewIds.stream().filter(review -> !onWork.containsKey(review)).toList();
        if (!others.isEmpty()) {
            var actionable = FeedbackStopReason.PERSON_ACTIONABLE.stream()
                    .map(Enum::name)
                    .toList();
            feedback.findNewestOnWork(workspaceId, others, developerId, actionable)
                    .forEach(row -> onWork.put(row.getReviewId(), row));
        }
        return onWork;
    }

    /**
     * For each row, by its ID, the row whose copy the card reads (CARD-COMMANDS § 11 G4 and G6). A repair's edit replaces
     * a posted copy in place, and the card reads the newest edit. A newer send of the same work and person replaces a copy
     * before its first write, and the card reads the on-work feedback whose send did (G6); without one, the row has no
     * entry and the card has no copy. All rows take their steps together, one read of each kind per step.
     */
    Map<UUID, Feedback> current(long workspaceId, long developerId, Collection<Feedback> rows) {
        var current = new HashMap<UUID, Feedback>();
        Map<UUID, Feedback> walking = rows.stream().collect(Collectors.toMap(Feedback::getId, Function.identity()));
        // Each step goes to a higher generation, so no row comes back; the set ends the walk on any rows all the same.
        var visited = new HashSet<Map.Entry<UUID, UUID>>();
        while (!walking.isEmpty()) {
            var replaced = new HashMap<UUID, Feedback>();
            walking.forEach((start, row) -> {
                if (row.getState() != FeedbackState.REPLACED) current.put(start, row);
                else if (visited.add(Map.entry(start, row.getId()))) replaced.put(start, row);
            });
            walking = replaced.isEmpty() ? Map.of() : step(workspaceId, developerId, replaced, current);
        }
        return current;
    }

    /** One step from each replaced row. A replaced row that stays the card's row goes into {@code current}. */
    private Map<UUID, Feedback> step(
            long workspaceId, long developerId, Map<UUID, Feedback> replaced, Map<UUID, Feedback> current) {
        var ids = replaced.values().stream().map(Feedback::getId).distinct().toList();
        var edits = feedback.findNewestEdits(workspaceId, ids).stream()
                .collect(Collectors.toMap(edit -> Objects.requireNonNull(edit.getReplacesId()), Function.identity()));
        var unedited = ids.stream().filter(id -> !edits.containsKey(id)).toList();
        var posted = ownCopies(workspaceId, unedited).entrySet().stream()
                .filter(own -> own.getValue().stream().anyMatch(copy -> copy.getPostedAt() != null))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        var unposted = unedited.stream().filter(id -> !posted.contains(id)).toList();
        var superseded = unposted.isEmpty()
                ? Map.<UUID, UUID>of()
                : feedback.findSuperseded(workspaceId, unposted, developerId).stream()
                        .collect(Collectors.toMap(
                                FeedbackRepository.Superseded::getReplacedId,
                                FeedbackRepository.Superseded::getSupersedingId));
        var newer = superseded.isEmpty()
                ? Map.<UUID, Feedback>of()
                : feedback.findByWorkspaceIdAndIdIn(workspaceId, superseded.values()).stream()
                        .collect(Collectors.toMap(Feedback::getId, Function.identity()));
        var next = new HashMap<UUID, Feedback>();
        replaced.forEach((start, row) -> {
            var edit = edits.get(row.getId());
            var superseding = superseded.get(row.getId());
            if (edit != null) next.put(start, edit);
            else if (posted.contains(row.getId())) current.put(start, row);
            else if (superseding != null) next.put(start, Objects.requireNonNull(newer.get(superseding)));
        });
        return next;
    }

    /**
     * The on-work feedback among these whose send a newer send outran: a send of the same copy lane took a higher
     * generation before any of their copies started a write. The send fence then refuses their send when it runs
     * ({@code FeedbackSendTransactions#belowFloor}), so it never writes.
     */
    Set<UUID> outrun(long workspaceId, long developerId, Collection<UUID> unwritten) {
        if (unwritten.isEmpty()) return Set.of();
        return feedback.findSuperseded(workspaceId, unwritten, developerId).stream()
                .map(FeedbackRepository.Superseded::getReplacedId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The copies of these on-work feedback that rest on a result marked incorrect. */
    Set<UUID> incorrectCopies(long workspaceId, Collection<UUID> ids) {
        return copies.incorrectCopyIdsOf(workspaceId, ids);
    }

    /** The copies of each of these on-work feedback, in their order. */
    Map<UUID, List<FeedbackCopy>> ownCopies(long workspaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return copies.findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(FeedbackCopy::getFeedbackId));
    }
}
