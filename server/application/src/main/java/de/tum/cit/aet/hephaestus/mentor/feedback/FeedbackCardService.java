package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommand;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandState;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.CardCommandDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.CopyEditState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CardProblemDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyNoteDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardDTO.CopyWordsDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageWords;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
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
@OwnerScope.StoredOwnerOperation
public class FeedbackCardService {

    private final FeedbackRepository feedback;
    private final FeedbackCopyWalk walk;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyRepository copyRows;
    private final FeedbackVisibilityService visibility;
    private final FeedbackSendQueue sends;
    private final ProductReferenceQuery items;
    private final PracticePageWords pageWords;
    private final CurrentDeveloperLookup currentDeveloper;
    private final CardCommandRepository commands;
    private final OwnerScope owners;
    private final Clock clock;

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

    private static final Set<FeedbackDecisionAction> WITHDRAW_OR_RESTORE =
            EnumSet.of(FeedbackDecisionAction.WITHDRAW, FeedbackDecisionAction.RESTORE);

    /** What the card read of a card that shows only its copy carries of the copy's words: none. */
    private static final CopyWordsDTO NO_WORDS = new CopyWordsDTO(null, List.of());

    /** The states of a copy that reached the work: posted, retracted, or written with an unknown result (G3). */
    private static final Set<FeedbackCopyState> REACHED_WORK =
            EnumSet.of(FeedbackCopyState.POSTED, FeedbackCopyState.RETRACTED, FeedbackCopyState.WRITE_STARTED);

    /**
     * The card of a practice-page feedback that the page shows its person. Anything else, including an item that takes
     * no copy on the work, reads as the same unknown feedback.
     */
    @Transactional(readOnly = true)
    public FeedbackCardDTO card(long workspaceId, UUID feedbackId) {
        return read(workspaceId, feedbackId).card();
    }

    /** A card with the on-work feedback that it reads, which a command acts on. */
    public record Read(
            FeedbackCardDTO card,
            long developerId,
            @Nullable Feedback row) {}

    /** {@link #card}, for a caller that already runs in a transaction and acts on the row the card read. */
    public Read read(long workspaceId, UUID feedbackId) {
        long developerId = currentDeveloper.currentDeveloperId().orElseThrow(() -> unknown(feedbackId));
        var carded = carded(workspaceId, developerId, List.of(feedbackId), false)
                .cards()
                .get(feedbackId);
        if (carded == null) throw unknown(feedbackId);
        // The authorized page fixes the workspace for this read and any command on the card.
        owners.ofWorkspaceJob(workspaceId);
        var row = carded.row();
        var facts = facts(workspaceId, developerId, row == null ? List.of() : List.of(row));
        var status = status(carded, developerId, facts);
        if (!held(carded, status.state(), developerId, facts)) throw unknown(feedbackId);
        // A card whose words the page does not show shows only its copy: none of the copy's words or problems either.
        boolean copyOnly = (carded.replaced() && !carded.kept())
                || !pageWords.withWords(workspaceId, List.of(carded.page())).contains(feedbackId);
        FeedbackCardDTO card = row != null
                ? card(row, carded.item(), status, facts, copyOnly)
                : carded.updatedLater()
                        ? new FeedbackCardDTO.UpdatedLater(carded.item())
                        : new FeedbackCardDTO.NoCopy(carded.item());
        return new Read(
                withCommands(card, status.state(), row, carded.replaced() || copyOnly, developerId, facts),
                developerId,
                row);
    }

    /**
     * What the practice page reads about one card's copy, and whether the copy keeps the card on the page ({@link
     * #stays}).
     */
    public record CardCopy(ItemRefDTO item, FeedbackCopySummaryDTO summary, boolean stays) {}

    /**
     * What the practice page reads about the copies of its cards. {@code cards} has the copy of each card that has one.
     * {@code copyOnly} is the replaced feedback that the page did not ask about, whose copy keeps its card on the page
     * ({@link #stays}): its card shows only its copy.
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
        var statuses = new HashMap<UUID, Status>();
        carded.cards().forEach((id, card) -> statuses.put(id, status(card, developerId, facts)));
        var candidates = statuses.entrySet().stream()
                .filter(entry -> REMOVABLE.contains(entry.getValue().state()))
                .map(Map.Entry::getKey)
                .toList();
        var removable = candidates.isEmpty()
                ? Set.<UUID>of()
                : copyRows.withRemovableCopy(workspaceId, developerId, candidates);
        carded.cards().forEach((id, card) -> {
            var row = card.row();
            var status = Objects.requireNonNull(statuses.get(id));
            if (held(card, status.state(), developerId, facts))
                cards.put(
                        id,
                        new CardCopy(
                                card.item(),
                                new FeedbackCopySummaryDTO(
                                        status.state(),
                                        status.state() == FeedbackCardCopyState.STAGED ? status.at() : null,
                                        removable.contains(id)),
                                row != null && stays(status.state(), row, developerId, facts)));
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
     * reads no copy and has no controls: the copy has one set of them ({@link FeedbackCopyWalk#readers}).
     */
    private record Carded(
            Feedback page,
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
        var sameWork =
                pages.values().stream().map(Feedback::getReviewId).distinct().toArray(UUID[]::new);
        if (sameWork.length > 0 || withLiveCopies)
            feedback.findPracticePageOnTheSameWork(workspaceId, developerId, sameWork, withLiveCopies)
                    .forEach(row -> pages.putIfAbsent(row.getId(), row));
        if (pages.isEmpty()) return new CardedRead(Map.of(), List.of());
        var replaced = pages.values().stream()
                .filter(row -> row.getState() == FeedbackState.REPLACED)
                .map(Feedback::getId)
                .toList();
        var kept =
                replaced.isEmpty() ? Set.<UUID>of() : Set.copyOf(feedback.findKeptForItsAnswer(workspaceId, replaced));
        var reviewIds =
                pages.values().stream().map(Feedback::getReviewId).distinct().toList();
        // A practice-page feedback names no item: its review does.
        var itemIds = feedback.findReviewItems(workspaceId, reviewIds).stream()
                .collect(Collectors.toMap(
                        FeedbackRepository.ReviewItem::getReviewId, FeedbackRepository.ReviewItem::getItemId));
        var references = items.referenced(workspaceId, itemIds.values());
        var onWork = walk.onWork(workspaceId, reviewIds, developerId);
        var current = walk.current(workspaceId, developerId, onWork.values());
        var rows = new HashMap<UUID, Feedback>();
        pages.values().forEach(page -> {
            var composed = onWork.get(page.getReviewId());
            var row = composed == null ? null : current.get(composed.getId());
            if (row != null) rows.put(page.getId(), row);
        });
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
            Long itemId = itemIds.get(page.getReviewId());
            var item = itemId == null ? null : references.get(itemId);
            if (item == null || !walk.takesCopy(item.ref().kind())) continue;
            carded.put(
                    page.getId(),
                    new Carded(
                            page,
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
     * replaced card stays while its copy does ({@link #stays}).
     */
    private boolean held(Carded carded, FeedbackCardCopyState state, long developerId, Facts facts) {
        var row = carded.row();
        return carded.kept() || (row != null && stays(state, row, developerId, facts));
    }

    /**
     * Whether the copy keeps its card on the page, past the closed-card window, a narrowed mode or missing evidence:
     * the copy is live ({@link #live}), or its newest command was refused, and the page shows why for as long as it
     * shows a closed card.
     */
    private boolean stays(FeedbackCardCopyState state, Feedback row, long developerId, Facts facts) {
        return live(state, row, developerId, facts) || facts.refusedAndShown(row, clock.instant());
    }

    /**
     * Whether the copy is live: a send of it runs, or it offers the person a command that takes it off the work or puts it
     * back. No card leaves the practice page while its copy is live.
     */
    private boolean live(FeedbackCardCopyState state, Feedback row, long developerId, Facts facts) {
        // As for a replaced card, which offers only these two commands: posting words that missed their deadline is not
        // a command on a copy that reached the work.
        return facts.runningSend(row)
                || !offered(state, row, true, developerId, facts).isEmpty();
    }

    /** What the rules of a card read about the rows of the copies, read once for all of them. */
    private record Facts(
            Map<UUID, List<FeedbackCopy>> copiesById,
            Map<UUID, List<FeedbackCopy>> editedById,
            Map<UUID, List<FeedbackDecision>> decisionsById,
            Set<UUID> withdrawn,
            Set<UUID> incorrectCopies,
            Map<UUID, FeedbackSend> sendsById,
            Map<UUID, CardCommand> newestCommandsById,
            Set<UUID> outrun) {

        List<FeedbackCopy> copies(Feedback row) {
            return copiesById.getOrDefault(row.getId(), List.of());
        }

        /**
         * The copies that the card shows on the work. After a withdrawal, a retracted copy whose restore the provider
         * did not confirm is one of them, because its words can be back.
         */
        List<FeedbackCopy> onWork(Feedback row) {
            boolean withdrawnNow = withdrawn.contains(row.getId());
            return copies(row).stream()
                    .filter(copy ->
                            copy.getState() == FeedbackCopyState.POSTED || (withdrawnNow && copy.restoreUnconfirmed()))
                    .toList();
        }

        /** The comments that this edit has not changed: they are on the work with the words of the copy that it edits. */
        List<FeedbackCopy> unchanged(Feedback edit) {
            var changed = copies(edit).stream()
                    .filter(copy -> copy.getPostedAt() != null)
                    .map(FeedbackCopy::getPosition)
                    .collect(Collectors.toSet());
            return editedById.getOrDefault(edit.getId(), List.of()).stream()
                    .filter(copy ->
                            copy.getState() == FeedbackCopyState.POSTED && !changed.contains(copy.getPosition()))
                    .toList();
        }

        /**
         * Whether the row is an edit that is not confirmed on each comment: its send runs or waits, or it ended and left
         * the result of a write unknown. The comments are on the work either way.
         */
        boolean editing(Feedback row) {
            return ((row.getState() == FeedbackState.READY && openSend(row).isPresent())
                            || row.getState() == FeedbackState.UNCONFIRMED)
                    && !withdrawn.contains(row.getId())
                    && !unchanged(row).isEmpty();
        }

        /** Newest first. */
        List<FeedbackDecision> decisions(Feedback row) {
            return decisionsById.getOrDefault(row.getId(), List.of());
        }

        /** The send of the copy that is pending or running. */
        Optional<FeedbackSend> openSend(Feedback row) {
            return Optional.ofNullable(sendsById.get(row.getId()))
                    .filter(send -> send.getState() != FeedbackSendState.DONE);
        }

        /**
         * Whether a send of the copy is pending or running and can still write: a send that a newer send outran before
         * its first write never writes ({@link FeedbackCopyWalk#outrun}).
         */
        boolean runningSend(Feedback row) {
            return openSend(row).isPresent() && !outrun.contains(row.getId());
        }

        /** Whether the newest command on the copy was refused, and the page still shows it as a closed card. */
        boolean refusedAndShown(Feedback row, Instant now) {
            var command = newestCommandsById.get(row.getId());
            var settledAt = command == null ? null : command.getSettledAt();
            return command != null
                    && command.getState() == CardCommandState.REFUSED
                    && settledAt != null
                    && !settledAt
                            .plus(PracticePageFeedbackService.CLOSED_CARD_STAYS)
                            .isBefore(now);
        }

        /**
         * Whether main's restore can put a retracted copy back, G22's rule for a restore. It restores a copy on no
         * result marked incorrect, and sends only for one. A copy whose restore failed for good, such as one that the
         * provider no longer has, stays retracted, and so does every copy once the policy found that the work moved on.
         */
        boolean restorable(Feedback row) {
            var egress = row.getChecks().get(FeedbackCheckStage.EGRESS);
            if (egress != null
                    && egress.checks().stream()
                            .anyMatch(check ->
                                    !check.allowed() && FeedbackStopReason.WORK_MOVED_ON.contains(check.reason())))
                return false;
            return copies(row).stream()
                    .anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED
                            && !incorrectCopies.contains(copy.getId())
                            && (copy.getLastError() == null || copy.correctionRetryable()));
        }
    }

    /**
     * The facts of these rows, with the newest command on each copy: a refused one keeps every card of the copy on the
     * page for a while.
     */
    private Facts facts(long workspaceId, long developerId, List<Feedback> rows) {
        if (rows.isEmpty())
            return new Facts(Map.of(), Map.of(), Map.of(), Set.of(), Set.of(), Map.of(), Map.of(), Set.of());
        var ids = rows.stream().map(Feedback::getId).distinct().toList();
        // The authorized page fixes the workspace, as for a card read: commands are rows of its owner.
        owners.ofWorkspaceJob(workspaceId);
        var newestCommands = commands.findNewest(workspaceId, ids).stream()
                .collect(Collectors.toMap(CardCommand::getCopyFeedbackId, Function.identity()));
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
        return new Facts(
                own,
                edited(workspaceId, rows),
                visibility.history(workspaceId, ids),
                visibility.withdrawnAt(workspaceId, ids).keySet(),
                walk.incorrectCopies(workspaceId, ids),
                current,
                newestCommands,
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

    /**
     * The card's revision and what the person can command now (CARD-COMMANDS § 11 G16). Nothing is allowed while a send
     * of the copy is pending or running, or a command is open, or on a replaced row: the revision that replaced it takes
     * its decisions. A wordless card, of a replaced feedback or one that shows only its copy, only takes the copy off the
     * work and puts it back.
     */
    private FeedbackCardDTO withCommands(
            FeedbackCardDTO card,
            FeedbackCardCopyState state,
            @Nullable Feedback row,
            boolean wordless,
            long developerId,
            Facts facts) {
        var pending =
                row == null ? Optional.<CardCommand>empty() : commands.findPending(row.getWorkspaceId(), row.getId());
        boolean idle = row != null && pending.isEmpty() && facts.openSend(row).isEmpty();
        var allowed =
                row != null && idle ? offered(state, row, wordless, developerId, facts) : List.<CardCommandKind>of();
        // Only what the card shows, so the revision of a hidden card keeps an admin's decision from the person (G21).
        String revision = revision(String.join(
                "|",
                card.toString(),
                allowed.toString(),
                pending.map(command -> command.getOperationId().toString()).orElse("")));
        return card.withCommands(
                revision, allowed, pending.map(CardCommandDTO::of).orElse(null));
    }

    /**
     * The command that each card allows while nothing runs on its copy (§ 4.3, § 11 G15, G22 and G25). A replaced row
     * allows none: the revision that replaced it takes its decisions. With {@code wordless}, the card of a replaced
     * feedback or one that shows only its copy, the person never read the words on the card, so it posts none of them:
     * it only takes the copy off the work and puts back what the person took off.
     */
    private List<CardCommandKind> offered(
            FeedbackCardCopyState state, Feedback row, boolean wordless, long developerId, Facts facts) {
        if (row.getState() == FeedbackState.REPLACED) return List.of();
        long workspaceId = row.getWorkspaceId();
        return switch (state) {
            // After a withdrawal, only a retraction that may still succeed is offered again, main's retry rule (G22).
            // An edit with an unknown write offers none: nothing could confirm the removal of that comment.
            case POSTED ->
                !facts.editing(row)
                                && (!facts.withdrawn().contains(row.getId())
                                        || facts.copies(row).stream().anyMatch(FeedbackCopy::removalRetryable))
                        ? List.of(CardCommandKind.WITHDRAW)
                        : List.of();
            // A newer review's copy of the same work and person takes the copy lane's next generation, so posting the
            // older words would supersede it (G26). A wordless card posts no words that never reached the work.
            case DEADLINE_PASSED ->
                !wordless
                                && feedback.findSuperseding(workspaceId, row.getId(), row.getDeveloperId())
                                        .isEmpty()
                        ? List.of(CardCommandKind.POST_EXACT)
                        : List.of();
            // The person undoes only their own withdrawals, never an admin's, before or after theirs (G25).
            case WITHDRAWN ->
                FeedbackVisibilityService.onlyOwnWithdrawals(facts.decisions(row), developerId) && facts.restorable(row)
                        ? List.of(CardCommandKind.POST_EXACT)
                        : List.of();
            default -> List.of();
        };
    }

    private static String revision(String facts) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(facts.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    /** What the copy's rows decide about its card: the state, and the time and reason that the state states. */
    private record Status(
            FeedbackCardCopyState state,
            @Nullable Instant at,
            @Nullable String reason) {

        static Status of(FeedbackCardCopyState state) {
            return new Status(state, null, null);
        }

        static Status timed(FeedbackCardCopyState state, @Nullable Instant at) {
            return new Status(state, at, null);
        }
    }

    /** What the card says about its copy: a later review's card has it, the card has none, or its rows decide. */
    private Status status(Carded carded, long developerId, Facts facts) {
        var row = carded.row();
        if (carded.updatedLater()) return Status.of(FeedbackCardCopyState.UPDATED_LATER);
        return row == null ? Status.of(FeedbackCardCopyState.NONE) : status(row, developerId, facts);
    }

    /**
     * The rules of CARD-COMMANDS § 3.4 with § 11 G2, G3, G6 and G7, in order; the first that matches decides. A state
     * that {@link FeedbackState#VISIBLE_TO_DEVELOPER} keeps from the person reads as no copy.
     */
    private Status status(Feedback row, long developerId, Facts facts) {
        var own = facts.copies(row);
        var removal = removal(own);
        if (removal != null) return Status.of(removal);
        boolean posted = !facts.onWork(row).isEmpty();
        // A copy still on the work reads as posted until it is retracted (G2).
        if (facts.withdrawn().contains(row.getId()) && !posted) {
            // The person's own withdrawal stays as the person saw it until the person decides again, also after an
            // admin's later withdrawal (G25).
            return FeedbackVisibilityService.lastBy(facts.decisions(row), developerId, WITHDRAW_OR_RESTORE)
                    .filter(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW)
                    .map(decision -> Status.timed(FeedbackCardCopyState.WITHDRAWN, decision.getDecidedAt()))
                    .orElseGet(() -> Status.of(FeedbackCardCopyState.NONE));
        }
        if (facts.editing(row)) return Status.of(FeedbackCardCopyState.POSTED);
        Instant started = own.stream()
                .map(FeedbackCopy::getWriteStartedAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(null);
        if (row.getState() == FeedbackState.UNCONFIRMED) {
            return Status.timed(
                    facts.openSend(row).isPresent()
                            ? FeedbackCardCopyState.POSTING
                            : FeedbackCardCopyState.READBACK_FAILED,
                    started);
        }
        if (posted) return Status.of(FeedbackCardCopyState.POSTED);
        // A restore of retracted copies: it posts while its send runs; once it ends, the withdrawal it undid stands.
        // A send restores only a copy that rests on no result marked incorrect, the corrector's own rule.
        if (own.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED)) {
            var restore = facts.openSend(row)
                    .filter(send -> own.stream()
                            .anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED
                                    && !facts.incorrectCopies().contains(copy.getId())));
            if (restore.isPresent()) {
                // No copy records when a restore wrote. A send that was already running takes the restore over, so
                // the card states the later of its queue time and the restore decision (G11).
                Instant queued = restore.get().getCreatedAt();
                Instant restoredAt = last(facts.decisions(row), FeedbackDecisionAction.RESTORE)
                        .map(FeedbackDecision::getDecidedAt)
                        .filter(queued::isBefore)
                        .orElse(queued);
                return Status.timed(FeedbackCardCopyState.POSTING, restoredAt);
            }
            return last(facts.decisions(row), FeedbackDecisionAction.WITHDRAW)
                    .filter(decision -> Objects.equals(decision.getActorAccountId(), developerId))
                    .map(decision -> Status.timed(FeedbackCardCopyState.WITHDRAWN, decision.getDecidedAt()))
                    .orElseGet(() -> Status.of(FeedbackCardCopyState.NONE));
        }
        FeedbackStopReason reason = row.getStopReason();
        return switch (row.getState()) {
            case READY ->
                started != null
                        ? Status.timed(FeedbackCardCopyState.POSTING, started)
                        // The send stores a deadline until its first write. A repair has none.
                        : Status.timed(
                                FeedbackCardCopyState.STAGED,
                                facts.openSend(row)
                                        .map(FeedbackSend::getExpiresAt)
                                        .orElse(null));
            case WITHHELD -> {
                if (reason == null || !FeedbackStopReason.PERSON_ACTIONABLE.contains(reason))
                    yield Status.of(FeedbackCardCopyState.NONE);
                yield reason == FeedbackStopReason.DEADLINE_PASSED
                        ? Status.of(FeedbackCardCopyState.DEADLINE_PASSED)
                        : new Status(FeedbackCardCopyState.WITHHELD, null, reason.name());
            }
            // An on-work send that fails sets no stop reason: readback proved the copy absent.
            case FAILED -> new Status(FeedbackCardCopyState.WITHHELD, null, "DELIVERY_FAILED");
            case AWAITING_APPROVAL, REJECTED, REPLACED, DELIVERED -> Status.of(FeedbackCardCopyState.NONE);
            case UNCONFIRMED -> throw new IllegalStateException("Read above: " + row.getState());
        };
    }

    /**
     * What the person's removal left on the work. {@code null} without one, when nothing reached the work, or when
     * another comment of the same feedback stays there.
     */
    private static @Nullable FeedbackCardCopyState removal(List<FeedbackCopy> own) {
        var asked = own.stream()
                .filter(copy -> copy.getRemovalAskedAt() != null && REACHED_WORK.contains(copy.getState()))
                .toList();
        if (asked.isEmpty()) return null;
        if (asked.stream()
                .anyMatch(copy -> copy.getState() != FeedbackCopyState.RETRACTED || copy.restoreUnconfirmed()))
            return FeedbackCardCopyState.REMOVAL_ASKED;
        return own.stream()
                        .anyMatch(
                                copy -> copy.getRemovalAskedAt() == null && copy.getState() == FeedbackCopyState.POSTED)
                ? null
                : FeedbackCardCopyState.REMOVED;
    }

    private static Optional<FeedbackDecision> last(List<FeedbackDecision> newestFirst, FeedbackDecisionAction action) {
        return newestFirst.stream()
                .filter(decision -> decision.getAction() == action)
                .findFirst();
    }

    /**
     * The card of the status, with the words and problems that the state shows. A card that shows only its copy shows
     * neither: the person reads the copy on the work itself.
     */
    private FeedbackCardDTO card(Feedback row, ItemRefDTO item, Status status, Facts facts, boolean copyOnly) {
        var own = facts.copies(row);
        return switch (status.state()) {
            case NONE -> new FeedbackCardDTO.NoCopy(item);
            case STAGED ->
                copyOnly
                        ? new FeedbackCardDTO.Staged(item, status.at(), NO_WORDS, List.of())
                        : new FeedbackCardDTO.Staged(item, status.at(), words(row, own), problems(row));
            case POSTING, READBACK_FAILED ->
                // A send projects UNCONFIRMED only from a fenced copy, so a write start is there.
                new FeedbackCardDTO.WriteStarted(
                        status.state().name(),
                        item,
                        Objects.requireNonNull(status.at(), () -> "Unconfirmed " + row.getId() + " has no write."));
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
                        copyOnly ? NO_WORDS : withdrawnWords(row, own),
                        Objects.requireNonNull(status.at()),
                        "PERSON");
            case DEADLINE_PASSED ->
                new FeedbackCardDTO.DeadlinePassed(
                        item, copyOnly ? NO_WORDS : missedWords(row, own, facts.incorrectCopies()));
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
    private @Nullable CopyEditState edit(Feedback row, List<FeedbackCopy> own, Facts facts) {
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

    /**
     * The words of the copies that the person's withdrawal took off the work (F8). A copy that never started its write
     * never reached the work, and the summary is there only while its copy was.
     */
    private static CopyWordsDTO withdrawnWords(Feedback row, List<FeedbackCopy> own) {
        return ownWords(
                row,
                own.stream()
                        .filter(copy -> REACHED_WORK.contains(copy.getState()))
                        .toList());
    }

    /**
     * The words that {@code POST_EXACT} posts: the copies that missed the deadline before their first write, on no
     * result marked incorrect ({@link FeedbackCopyRepository#planMissed}).
     */
    private static CopyWordsDTO missedWords(Feedback row, List<FeedbackCopy> own, Set<UUID> incorrect) {
        return ownWords(
                row,
                own.stream()
                        .filter(copy -> copy.getState() == FeedbackCopyState.WITHHELD
                                && copy.getStopReason() == FeedbackStopReason.DEADLINE_PASSED
                                && copy.getWriteStartedAt() == null
                                && !incorrect.contains(copy.getId()))
                        .toList());
    }

    /** The words of these copies; the summary only while its own copy is among them. */
    private static CopyWordsDTO ownWords(Feedback row, List<FeedbackCopy> chosen) {
        var words = words(row, chosen);
        return chosen.stream().anyMatch(copy -> copy.getKind() == FeedbackCopyKind.SUMMARY)
                ? words
                : new CopyWordsDTO(null, words.notes());
    }

    private static CopyWordsDTO words(Feedback row, List<FeedbackCopy> own) {
        var notes = own.stream()
                .<CopyNoteDTO>mapMulti((copy, out) -> {
                    if (copy.getKind() == FeedbackCopyKind.LINE_NOTE)
                        out.accept(new CopyNoteDTO.LineNote(
                                FeedbackCopyKind.LINE_NOTE.name(),
                                Objects.requireNonNull(copy.getPath()),
                                Objects.requireNonNull(copy.getStartLine()),
                                Objects.requireNonNull(copy.getEndLine()),
                                copy.getSide(),
                                Objects.requireNonNull(copy.getBody())));
                    else if (copy.getKind() == FeedbackCopyKind.FILE_NOTE)
                        out.accept(new CopyNoteDTO.FileNote(
                                FeedbackCopyKind.FILE_NOTE.name(),
                                Objects.requireNonNull(copy.getPath()),
                                Objects.requireNonNull(copy.getBody())));
                })
                .toList();
        // A copy's summary posts its feedback's body, and a copy whose notes say everything has none (G8).
        return new CopyWordsDTO(row.getBody(), notes);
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
