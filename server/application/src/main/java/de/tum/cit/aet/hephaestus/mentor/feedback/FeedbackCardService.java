package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.CopyEditState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CardProblemDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyWordsDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageWords;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The card of the copy on the work, read from rows for the person whose practice-page feedback it is
 * (CARD-COMMANDS § 3). Unlike the practice page, it records nothing: reading the card is not delivery.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCardService {

    private final FeedbackRepository feedback;
    private final FeedbackCopyWalk walk;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyRepository copyRows;
    private final FeedbackVisibilityService visibility;
    private final FeedbackSendQueue sends;
    private final ProductReferenceQuery items;
    private final PracticePageWords pageWords;
    private final PracticePageFeedbackBasis pageBasis;
    private final CurrentDeveloperLookup currentDeveloper;
    private final RecipientWork recipientWork;
    private final Removals removals;

    /** The states of a practice-page feedback that has a card: current, and replaced. */
    private static final Set<FeedbackState> CARDED =
            EnumSet.of(FeedbackState.READY, FeedbackState.DELIVERED, FeedbackState.REPLACED);

    /** The states of a copy that is on the work or can still get there. A removal can end without success. */
    private static final Set<FeedbackCardCopyState> REMOVABLE = Set.of(
            FeedbackCardCopyState.STAGED,
            FeedbackCardCopyState.POSTING,
            FeedbackCardCopyState.POSTED,
            FeedbackCardCopyState.READBACK_FAILED,
            FeedbackCardCopyState.REMOVAL_ASKED);

    /** What the card read of a card that shows only its copy carries of the copy's words: none. */
    private static final CopyWordsDTO NO_WORDS = new CopyWordsDTO(null, List.of());

    /**
     * The card of a practice-page feedback that the page shows its person. Anything else, including an item that takes
     * no copy on the work, reads as the same unknown feedback.
     */
    @Transactional(readOnly = true)
    public FeedbackCardDTO card(long workspaceId, UUID feedbackId) {
        long developerId = currentDeveloper.currentDeveloperId().orElseThrow(() -> unknown(feedbackId));
        var onWork = feedback.findShown(feedbackId, workspaceId)
                .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK
                        && row.getDeliveredAt() != null
                        && row.getDeveloperId() == developerId);
        if (onWork.isPresent()) {
            var row = onWork.orElseThrow();
            var evidence = pageBasis.cardEvidence(workspaceId, List.of(row)).getOrDefault(feedbackId, List.of());
            var practices = pageBasis.practices(workspaceId, evidence);
            if (evidence.isEmpty()
                    || evidence.stream().anyMatch(result -> !practices.containsKey(result.practiceId()))) {
                throw unknown(feedbackId);
            }
            var item =
                    items.items(workspaceId, List.of(row.getReviewedItemId())).get(row.getReviewedItemId());
            if (item == null) throw unknown(feedbackId);
            var facts = facts(workspaceId, developerId, List.of(row));
            return card(
                    row,
                    item,
                    facts.status(row, developerId),
                    facts,
                    row.getState() == FeedbackState.REPLACED
                            || facts.withdrawn().contains(feedbackId));
        }
        var carded = carded(workspaceId, developerId, List.of(feedbackId), false)
                .cards()
                .get(feedbackId);
        if (carded == null) throw unknown(feedbackId);
        var row = carded.row();
        var facts = facts(workspaceId, developerId, row == null ? List.of() : List.of(row));
        var status = status(carded, developerId, facts);
        if (!held(carded, status.state(), facts)) throw unknown(feedbackId);
        // A card whose words the page does not show shows only its copy: none of the copy's words or problems either.
        boolean copyOnly = (carded.replaced() && !carded.kept())
                || !pageWords.withWords(workspaceId, List.of(carded.page())).contains(feedbackId);
        if (row != null) return card(row, carded.item(), status, facts, copyOnly);
        return carded.updatedLater()
                ? new FeedbackCardDTO.UpdatedLater(carded.item())
                : new FeedbackCardDTO.NoCopy(carded.item());
    }

    public FeedbackCopySummaryDTO onWorkSummary(Feedback row) {
        var facts = facts(row.getWorkspaceId(), row.getDeveloperId(), List.of(row));
        var state = facts.status(row, row.getDeveloperId()).state();
        return new FeedbackCopySummaryDTO(state, null, REMOVABLE.contains(state));
    }

    public Map<UUID, FeedbackCopySummaryDTO> onWorkSummaries(long workspaceId, long developerId, List<Feedback> rows) {
        var facts = facts(workspaceId, developerId, rows);
        return rows.stream().collect(Collectors.toMap(Feedback::getId, row -> {
            var state = facts.status(row, developerId).state();
            return new FeedbackCopySummaryDTO(state, null, REMOVABLE.contains(state));
        }));
    }

    /**
     * What the practice page reads about one card's copy, and whether the copy keeps the card on the page ({@link
     * FeedbackCardFacts#live}). {@code disagreeWith} is the on-work feedback that a card without words answers: a
     * disagreement with it can remove its comments. It is {@code null} when that is not possible.
     */
    public record CardCopy(
            ItemRefDTO item,
            FeedbackCopySummaryDTO summary,
            boolean stays,
            @Nullable UUID disagreeWith) {}

    /**
     * What the practice page reads about the copies of its cards. {@code cards} has the copy of each card that has one.
     * {@code copyOnly} is the replaced feedback that the page did not ask about, whose copy keeps its card on the page
     * ({@link FeedbackCardFacts#live}): its card shows only its copy.
     */
    public record Copies(Map<UUID, CardCopy> cards, List<Feedback> copyOnly) {

        /** The summary of each card's copy. */
        public Map<UUID, FeedbackCopySummaryDTO> summaries() {
            return cards.entrySet().stream()
                    .collect(Collectors.toUnmodifiableMap(
                            Map.Entry::getKey, entry -> entry.getValue().summary()));
        }
    }

    /**
     * The copy of the card of each of these practice-page feedback, in a fixed number of reads. A piece that {@link
     * #card} does not know for this person has no copy. With {@code withLiveCopies}, also each copy of the person on
     * which a replaced card is the only card.
     */
    @Transactional(readOnly = true)
    public Copies copies(long workspaceId, long developerId, Collection<UUID> feedbackIds, boolean withLiveCopies) {
        var carded = carded(workspaceId, developerId, feedbackIds, withLiveCopies);
        var facts = facts(
                workspaceId,
                developerId,
                carded.cards().values().stream()
                        .map(Carded::row)
                        .filter(Objects::nonNull)
                        .toList());
        var cards = new HashMap<UUID, CardCopy>();
        var statuses = new HashMap<UUID, FeedbackCardFacts.Status>();
        carded.cards().forEach((id, card) -> statuses.put(id, status(card, developerId, facts)));
        var candidates = new HashMap<UUID, Long>();
        statuses.forEach((id, status) -> {
            var card = Objects.requireNonNull(carded.cards().get(id));
            var row = card.row();
            // The request can withhold an edit before its first write. The original comment can still need removal.
            boolean retryRemoval = row != null
                    && facts.editedById().getOrDefault(row.getId(), List.of()).stream()
                            .anyMatch(copy -> copy.getRemovalAskedAt() != null && copy.removalRetryable());
            if (!REMOVABLE.contains(status.state()) && !retryRemoval) return;
            candidates.put(id, card.itemId());
            // A card without words answers the feedback on the work. Only one that its copy keeps on the page can need
            // it.
            if (row != null && facts.live(status.state(), row) && facts.answerable(status.state(), row))
                candidates.put(row.getId(), card.itemId());
        });
        var removable = candidates.isEmpty()
                ? Set.<UUID>of()
                : copyRows
                        .withRemovableCopy(
                                workspaceId, developerId, candidates.keySet(), Set.copyOf(candidates.values()))
                        .stream()
                        .filter(copy -> Objects.equals(candidates.get(copy.getFeedbackId()), copy.getItemId()))
                        .map(FeedbackCopyRepository.RemovableCopy::getFeedbackId)
                        .collect(Collectors.toSet());
        carded.cards().forEach((id, card) -> {
            var row = card.row();
            var status = Objects.requireNonNull(statuses.get(id));
            boolean stays = row != null && facts.live(status.state(), row);
            if (held(card, status.state(), facts))
                cards.put(
                        id,
                        new CardCopy(
                                card.item(),
                                new FeedbackCopySummaryDTO(
                                        status.state(),
                                        status.state() == FeedbackCardCopyState.STAGED ? status.at() : null,
                                        removable.contains(id)),
                                stays,
                                row != null && removable.contains(row.getId()) ? row.getId() : null));
        });
        var copyOnly = carded.discovered().stream()
                .filter(row -> cards.containsKey(row.getId()))
                .toList();
        return new Copies(Map.copyOf(cards), copyOnly);
    }

    /**
     * A practice-page feedback that has a card: the feedback, its work, the on-work feedback whose copy the card reads,
     * whether newer feedback replaced it, whether the page keeps it whatever its copy says (current feedback, and replaced
     * feedback that the page keeps for its answer), and whether a later review's card took over its copy. Such a card
     * reads no copy: a copy has one card ({@link FeedbackCopyWalk#readers}).
     */
    private record Carded(
            Feedback page,
            long itemId,
            ItemRefDTO item,
            @Nullable Feedback row,
            boolean replaced,
            boolean kept,
            boolean updatedLater) {}

    /** The cards, and the replaced feedback among them that the caller did not ask about. */
    private record CardedRead(Map<UUID, Carded> cards, List<Feedback> discovered) {}

    /**
     * The cards of these practice-page feedback. A card of current feedback reads its copy, unless the cards of a later
     * review read it. A replaced feedback has a card only if it reads its copy ({@link FeedbackCopyWalk#readers}). Both
     * rules look at every other feedback of the person on the same work, so the read takes it too. With {@code
     * withLiveCopies}, it also takes the feedback on each work where the person has a copy that reached the work, and
     * cards the replaced ones that read their copy.
     */
    private CardedRead carded(
            long workspaceId, long developerId, Collection<UUID> feedbackIds, boolean withLiveCopies) {
        var asked = Set.copyOf(feedbackIds);
        var pages = new LinkedHashMap<UUID, Feedback>();
        if (!asked.isEmpty())
            feedback.findShownByIds(asked, workspaceId).stream()
                    .filter(row -> row.getDeveloperId() == developerId
                            && row.getDestination() == FeedbackDestination.PRACTICE_PAGE
                            && CARDED.contains(row.getState()))
                    .forEach(row -> pages.put(row.getId(), row));
        var sameWork = pages.values().stream()
                .map(Feedback::getReviewedItemId)
                .distinct()
                .toArray(Long[]::new);
        if (sameWork.length > 0 || withLiveCopies)
            feedback.findPracticePageOnTheSameWork(workspaceId, developerId, sameWork, withLiveCopies)
                    .forEach(row -> pages.putIfAbsent(row.getId(), row));
        if (pages.isEmpty()) return new CardedRead(Map.of(), List.of());
        var readable = recipientWork
                .read(
                        workspaceId,
                        developerId,
                        pages.values().stream()
                                .map(Feedback::getReviewedItemId)
                                .distinct()
                                .toList())
                .readable();
        var heldPages = removals.heldInSnapshot(Removals.Held.FEEDBACK, pages.keySet());
        pages.values()
                .removeIf(page -> !readable.contains(page.getReviewedItemId()) || heldPages.contains(page.getId()));
        if (pages.isEmpty()) return new CardedRead(Map.of(), List.of());
        var replaced = pages.values().stream()
                .filter(row -> row.getState() == FeedbackState.REPLACED)
                .map(Feedback::getId)
                .toList();
        var kept =
                replaced.isEmpty() ? Set.<UUID>of() : Set.copyOf(feedback.findKeptForItsAnswer(workspaceId, replaced));
        var reviewIds =
                pages.values().stream().map(Feedback::getReviewId).distinct().toList();
        var references = items.referenced(
                workspaceId,
                pages.values().stream()
                        .map(Feedback::getReviewedItemId)
                        .distinct()
                        .toList());
        var onWork = walk.onWork(workspaceId, reviewIds, developerId);
        var current = walk.current(workspaceId, developerId, onWork.values());
        var rows = new HashMap<UUID, Feedback>();
        pages.values().forEach(page -> {
            var composed = onWork.get(page.getReviewId());
            var row = composed == null ? null : current.get(composed.getId());
            if (row != null) rows.put(page.getId(), row);
        });
        var heldCopies = removals.heldInSnapshot(
                Removals.Held.FEEDBACK,
                rows.values().stream().map(Feedback::getId).distinct().toList());
        rows.values().removeIf(row -> heldCopies.contains(row.getId()));
        var readers = FeedbackCopyWalk.readers(
                pages.values(),
                rows,
                visibility.withdrawnAt(workspaceId, pages.keySet()).keySet());
        var carded = new HashMap<UUID, Carded>();
        var discovered = new ArrayList<Feedback>();
        for (var page : pages.values()) {
            boolean isReplaced = page.getState() == FeedbackState.REPLACED;
            boolean updatedLater = readers.updatedLater().contains(page.getId());
            // Another feedback of the same work is the card of its copy, or the caller did not ask for a current one.
            if ((!readers.reading().contains(page.getId()) && !updatedLater)
                    || (!isReplaced && !asked.contains(page.getId()))) continue;
            long itemId = page.getReviewedItemId();
            var item = references.get(itemId);
            if (item == null || !walk.takesCopy(item.ref().kind())) continue;
            carded.put(
                    page.getId(),
                    new Carded(
                            page,
                            itemId,
                            item.reference(),
                            updatedLater ? null : rows.get(page.getId()),
                            isReplaced,
                            !isReplaced || kept.contains(page.getId()),
                            updatedLater));
            if (!asked.contains(page.getId())) discovered.add(page);
        }
        return new CardedRead(carded, discovered);
    }

    /**
     * Whether the card shows its copy. The page keeps current feedback, and replaced feedback for its answer. Any other
     * replaced card stays while its copy does ({@link FeedbackCardFacts#live}).
     */
    private boolean held(Carded carded, FeedbackCardCopyState state, FeedbackCardFacts facts) {
        var row = carded.row();
        return carded.kept() || (row != null && facts.live(state, row));
    }

    /** The facts of these rows. */
    private FeedbackCardFacts facts(long workspaceId, long developerId, List<Feedback> rows) {
        if (rows.isEmpty())
            return new FeedbackCardFacts(Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), Map.of(), Set.of());
        var ids = rows.stream().map(Feedback::getId).distinct().toList();
        var own = walk.ownCopies(workspaceId, ids);
        var current = sends.current(workspaceId, ids);
        // A send outruns another only before that one's first write, so only a send whose copies wrote nothing is
        // asked.
        var unwritten = ids.stream()
                .filter(id -> {
                    var send = current.get(id);
                    return send != null
                            && send.getState() != FeedbackSendState.DONE
                            && own.getOrDefault(id, List.of()).stream()
                                    .allMatch(copy -> copy.getWriteStartedAt() == null && copy.getPostedAt() == null);
                })
                .toList();
        return new FeedbackCardFacts(
                own,
                edited(workspaceId, rows),
                visibility.history(workspaceId, ids),
                visibility.withdrawnAt(workspaceId, ids).keySet(),
                walk.incorrectCopies(workspaceId, ids),
                current,
                walk.outrun(workspaceId, developerId, unwritten));
    }

    /** For each of these rows that is an edit, the copies that it edits. */
    private Map<UUID, List<FeedbackCopy>> edited(long workspaceId, List<Feedback> rows) {
        var edits = rows.stream()
                .filter(row -> row.getComposition().hasNonNull("editOf"))
                .collect(Collectors.toMap(
                        Feedback::getId,
                        row -> UUID.fromString(
                                row.getComposition().path("editOf").asString()),
                        (first, _) -> first));
        var copies = walk.ownCopies(workspaceId, Set.copyOf(edits.values()));
        return edits.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, edit -> copies.getOrDefault(edit.getValue(), List.of())));
    }

    /** What the card says about its copy: a later review's card has it, the card has none, or its rows decide. */
    private FeedbackCardFacts.Status status(Carded carded, long developerId, FeedbackCardFacts facts) {
        var row = carded.row();
        if (carded.updatedLater()) return FeedbackCardFacts.Status.of(FeedbackCardCopyState.UPDATED_LATER);
        return row == null ? FeedbackCardFacts.Status.of(FeedbackCardCopyState.NONE) : facts.status(row, developerId);
    }

    /**
     * The card of the status, with the words and problems that the state shows. A card that shows only its copy shows
     * neither: the person reads the copy on the work itself.
     */
    private FeedbackCardDTO card(
            Feedback row, ItemRefDTO item, FeedbackCardFacts.Status status, FeedbackCardFacts facts, boolean copyOnly) {
        var own = facts.copies(row);
        return switch (status.state()) {
            case NONE -> new FeedbackCardDTO.NoCopy(item);
            case STAGED ->
                copyOnly
                        ? new FeedbackCardDTO.Staged(item, status.at(), NO_WORDS, List.of())
                        : new FeedbackCardDTO.Staged(item, status.at(), facts.words(row), problems(row));
            case POSTING, READBACK_FAILED ->
                // Both states are read only from a copy whose write started.
                new FeedbackCardDTO.WriteStarted(
                        status.state().name(),
                        item,
                        Objects.requireNonNull(status.at(), () -> "Unconfirmed " + row.getId() + " has no write."),
                        status.state() == FeedbackCardCopyState.READBACK_FAILED
                                && own.stream().anyMatch(FeedbackCopy::visibilityUnknown));
            case POSTED ->
                facts.editing(row)
                        ? posted(
                                row,
                                item,
                                Stream.concat(facts.onWork(row).stream(), facts.unchanged(row).stream())
                                        .toList(),
                                facts.openSend(row).isPresent() ? CopyEditState.RUNNING : CopyEditState.PARTIAL,
                                copyOnly)
                        : posted(row, item, facts.onWork(row), edit(row, own, facts), copyOnly);
            case WITHDRAWN ->
                new FeedbackCardDTO.Withdrawn(
                        item,
                        copyOnly ? NO_WORDS : facts.withdrawnWords(row),
                        Objects.requireNonNull(status.at()),
                        "PERSON");
            case DEADLINE_PASSED ->
                new FeedbackCardDTO.DeadlinePassed(item, copyOnly ? NO_WORDS : facts.missedWords(row));
            case WITHHELD -> new FeedbackCardDTO.Withheld(item, Objects.requireNonNull(status.reason()));
            case UPDATED_LATER -> new FeedbackCardDTO.UpdatedLater(item);
            case REMOVAL_ASKED, REMOVED ->
                new FeedbackCardDTO.Removal(status.state().name(), item);
        };
    }

    private FeedbackCardDTO.Posted posted(
            Feedback row, ItemRefDTO item, List<FeedbackCopy> onWork, @Nullable CopyEditState edit, boolean copyOnly) {
        var refs = onWork.stream()
                .filter(copy -> copy.getPostedAt() != null)
                .map(copy -> new OwnFeedbackCopyRefDTO(
                        copy.getId(),
                        copy.getKind(),
                        copy.getExternalUrl(),
                        Objects.requireNonNull(copy.getPostedAt())))
                .toList();
        // A partial post has no delivery time of its own; its earliest copy went on the work first. The caller passes
        // one copy or more.
        Instant postedAt = Stream.concat(
                        Stream.ofNullable(row.getDeliveredAt()),
                        refs.stream().map(OwnFeedbackCopyRefDTO::postedAt).sorted())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Posted feedback " + row.getId() + " has no time."));
        return new FeedbackCardDTO.Posted(item, postedAt, refs, edit, copyOnly ? List.of() : problems(row));
    }

    /**
     * How far an edit of this posted copy is, or {@code null} when each comment shows the words of one feedback. An
     * edit that ended with an unknown write is {@code PARTIAL}, also when no comment is confirmed. An edit of the same
     * review replaces the row only when it is on each comment ({@link FeedbackCopyWalk#current}), so until
     * then it is not the card's row. An edit by a later review is, and its withdrawal takes off only what it changed.
     * A withdrawn copy is changed no further.
     */
    private @Nullable CopyEditState edit(Feedback row, List<FeedbackCopy> own, FeedbackCardFacts facts) {
        if (facts.withdrawn().contains(row.getId())) return null;
        long workspaceId = row.getWorkspaceId();
        var newest = feedback.findNewestEdits(workspaceId, List.of(row.getId())).stream()
                .findFirst();
        if (newest.isEmpty()) {
            if (!row.getComposition().hasNonNull("editOf") || !partly(own)) return null;
            return facts.openSend(row).isPresent() ? CopyEditState.RUNNING : CopyEditState.PARTIAL;
        }
        UUID id = newest.get().getId();
        boolean runs = sends.current(workspaceId, id)
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .isPresent();
        if (runs) return CopyEditState.RUNNING;
        return newest.get().getState() == FeedbackState.UNCONFIRMED
                        || partly(walk.ownCopies(workspaceId, List.of(id)).getOrDefault(id, List.of()))
                ? CopyEditState.PARTIAL
                : null;
    }

    private static boolean partly(List<FeedbackCopy> edited) {
        return edited.stream().anyMatch(copy -> copy.getPostedAt() != null)
                && edited.stream().anyMatch(copy -> copy.getPostedAt() == null);
    }

    private List<CardProblemDTO> problems(Feedback row) {
        return basis.findStatedProblems(row.getWorkspaceId(), row.getId()).stream()
                .map(problem -> new CardProblemDTO(problem.id(), problem.summary()))
                .toList();
    }

    private static EntityNotFoundException unknown(UUID feedbackId) {
        return new EntityNotFoundException("Feedback", feedbackId.toString());
    }
}
