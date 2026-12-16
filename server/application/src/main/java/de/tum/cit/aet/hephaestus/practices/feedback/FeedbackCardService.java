package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommand;
import de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandKind;
import de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandState;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.CardCommandDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CardProblemDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CopyNoteDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CopyWordsDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackCopyRefDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.practices.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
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
    private final FeedbackCopyRepository copies;
    private final FeedbackBasisRepository basis;
    private final FeedbackVisibilityService visibility;
    private final FeedbackSendQueue sends;
    private final ProductReferenceQuery items;
    private final ItemDescriptorRegistry catalog;
    private final CurrentDeveloperLookup currentDeveloper;
    private final FeedbackGate gate;
    private final CardCommandRepository commands;
    private final OwnerScope owners;
    private final Clock clock;

    private static final Set<FeedbackDecisionAction> WITHDRAW_OR_RESTORE =
            EnumSet.of(FeedbackDecisionAction.WITHDRAW, FeedbackDecisionAction.RESTORE);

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
        var carded =
                carded(workspaceId, developerId, List.of(feedbackId)).cards().get(feedbackId);
        if (carded == null) throw unknown(feedbackId);
        // The authorized page fixes the workspace for this read and any command on the card.
        owners.ofWorkspaceJob(workspaceId);
        var row = carded.row();
        var facts = facts(workspaceId, row == null ? List.of() : List.of(row), List.of(carded));
        var status = row == null ? Status.of(FeedbackCardCopyState.NONE) : status(row, developerId, facts);
        if (!held(carded, status.state(), developerId, facts)) throw unknown(feedbackId);
        FeedbackCardDTO card =
                row == null ? new FeedbackCardDTO.NoCopy(carded.item()) : card(row, carded.item(), status, facts);
        return new Read(
                withCommands(card, status.state(), row, carded.replaced(), developerId, facts), developerId, row);
    }

    /**
     * What the practice page reads about the cards of these practice-page feedback. {@code summaries} has the state of
     * each card and the deadline of a staged copy. {@code hidden} names each replaced feedback that the page shows only
     * for its copy, and whose copy no longer offers the person a command.
     */
    public record Copies(Map<UUID, FeedbackCopySummaryDTO> summaries, Set<UUID> hidden) {}

    /**
     * The state of the card of each of these practice-page feedback, the deadline of a staged copy, and the replaced
     * feedback that the page no longer shows, in a fixed number of reads. A piece that {@link #card} does not know for
     * this person has no summary.
     */
    @Transactional(readOnly = true)
    public Copies copies(long workspaceId, long developerId, Collection<UUID> feedbackIds) {
        var carded = carded(workspaceId, developerId, feedbackIds);
        var facts = facts(
                workspaceId,
                carded.cards().values().stream()
                        .map(Carded::row)
                        .filter(Objects::nonNull)
                        .toList(),
                carded.cards().values());
        var summaries = new HashMap<UUID, FeedbackCopySummaryDTO>();
        carded.cards().forEach((id, card) -> {
            var row = card.row();
            var status = row == null ? Status.of(FeedbackCardCopyState.NONE) : status(row, developerId, facts);
            if (held(card, status.state(), developerId, facts))
                summaries.put(
                        id,
                        new FeedbackCopySummaryDTO(
                                status.state(), status.state() == FeedbackCardCopyState.STAGED ? status.at() : null));
        });
        var hidden = carded.whileHeld().stream()
                .filter(id -> !summaries.containsKey(id))
                .collect(Collectors.toUnmodifiableSet());
        return new Copies(Map.copyOf(summaries), hidden);
    }

    /**
     * A practice-page feedback that has a card: its work, the on-work feedback whose copy the card reads, whether newer
     * feedback replaced it, and whether the page keeps it whatever its copy says.
     */
    private record Carded(ItemRefDTO item, @Nullable Feedback row, boolean replaced, boolean kept) {}

    /**
     * The cards, and each replaced feedback that the page shows only while its copy offers the person a command
     * ({@link #held}), whether or not its work takes a copy.
     */
    private record CardedRead(Map<UUID, Carded> cards, Set<UUID> whileHeld) {}

    private CardedRead carded(long workspaceId, long developerId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return new CardedRead(Map.of(), Set.of());
        var own = feedback.findShownByIds(feedbackIds, workspaceId).stream()
                .filter(row -> row.getDeveloperId() == developerId
                        && row.getDestination() == FeedbackDestination.PRACTICE_PAGE)
                .toList();
        // A replacement of the same work takes the decisions on the copy there. A replacement of other work leaves the
        // copy on the first work to the replaced card, which the page shows for its answer or while its copy offers a
        // command (findReadablePracticePage).
        var replaced = own.stream()
                .filter(row -> row.getState() == FeedbackState.REPLACED)
                .map(Feedback::getId)
                .toList();
        var otherWork = replaced.isEmpty()
                ? Map.<UUID, Boolean>of()
                : feedback.findReplacedOnOtherWork(workspaceId, replaced).stream()
                        .collect(Collectors.toMap(
                                FeedbackRepository.ReplacedOnOtherWork::getId,
                                FeedbackRepository.ReplacedOnOtherWork::getKept));
        var whileHeld = otherWork.entrySet().stream()
                .filter(entry -> !entry.getValue())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        var shown = own.stream()
                .filter(row -> row.getState() == FeedbackState.READY
                        || row.getState() == FeedbackState.DELIVERED
                        || otherWork.containsKey(row.getId()))
                .toList();
        if (shown.isEmpty()) return new CardedRead(Map.of(), whileHeld);
        var reviewIds = shown.stream().map(Feedback::getReviewId).distinct().toList();
        // A practice-page feedback names no item: its review does.
        var itemIds = feedback.findReviewItems(workspaceId, reviewIds).stream()
                .collect(Collectors.toMap(
                        FeedbackRepository.ReviewItem::getReviewId, FeedbackRepository.ReviewItem::getItemId));
        var references = items.referenced(workspaceId, itemIds.values());
        var onWork = onWork(workspaceId, reviewIds, developerId);
        var current = current(workspaceId, developerId, onWork.values());
        var carded = new HashMap<UUID, Carded>();
        for (var page : shown) {
            Long itemId = itemIds.get(page.getReviewId());
            var item = itemId == null ? null : references.get(itemId);
            if (item == null || !takesCopyOnWork(item.ref().kind())) continue;
            var composed = onWork.get(page.getReviewId());
            carded.put(
                    page.getId(),
                    new Carded(
                            item.reference(),
                            composed == null ? null : current.get(composed.getId()),
                            page.getState() == FeedbackState.REPLACED,
                            !whileHeld.contains(page.getId())));
        }
        return new CardedRead(carded, whileHeld);
    }

    /**
     * Whether the page shows the card. A replaced card that the page does not keep for its answer stays while its copy
     * offers the person a command, the withdrawal or the restore, and while a send of its copy runs. After its newest
     * command was refused, it stays as long as the page shows a closed card, so the person reads why.
     */
    private boolean held(Carded carded, FeedbackCardCopyState state, long developerId, Facts facts) {
        var row = carded.row();
        return carded.kept()
                || (row != null
                        && (facts.openSend(row).isPresent()
                                || facts.refusedAndShown(row, clock.instant())
                                || !offered(state, row, carded.replaced(), developerId, facts)
                                        .isEmpty()));
    }

    /** What the rules of a card read about the rows of the copies, read once for all of them. */
    private record Facts(
            Map<UUID, List<FeedbackCopy>> copiesById,
            Map<UUID, List<FeedbackDecision>> decisionsById,
            Set<UUID> withdrawn,
            Set<UUID> incorrectCopies,
            Map<UUID, FeedbackSend> sendsById,
            Set<UUID> approvalRequired,
            Map<UUID, CardCommand> newestCommandsById) {

        List<FeedbackCopy> copies(Feedback row) {
            return copiesById.getOrDefault(row.getId(), List.of());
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
                            && (copy.getLastError() == null || copy.getReadback() == FeedbackCopyReadback.TRANSIENT));
        }
    }

    /**
     * The facts of these rows. The newest commands are read only for the copies of {@code cards} that the page holds
     * only while their copy offers a command, so a read without such a card binds no owner scope.
     */
    private Facts facts(long workspaceId, List<Feedback> rows, Collection<Carded> cards) {
        if (rows.isEmpty()) return new Facts(Map.of(), Map.of(), Set.of(), Set.of(), Map.of(), Set.of(), Map.of());
        var ids = rows.stream().map(Feedback::getId).distinct().toList();
        var whileHeld = cards.stream()
                .filter(card -> !card.kept() && card.row() != null)
                .map(card -> Objects.requireNonNull(card.row()).getId())
                .distinct()
                .toList();
        Map<UUID, CardCommand> newestCommands = Map.of();
        if (!whileHeld.isEmpty()) {
            // The authorized page fixes the workspace, as for a card read: commands are rows of its owner.
            owners.ofWorkspaceJob(workspaceId);
            newestCommands = commands.findNewest(workspaceId, whileHeld).stream()
                    .collect(Collectors.toMap(CardCommand::getCopyFeedbackId, Function.identity()));
        }
        return new Facts(
                ownCopies(workspaceId, ids),
                visibility.history(workspaceId, ids),
                visibility.withdrawnAt(workspaceId, ids).keySet(),
                copies.incorrectCopyIdsOf(workspaceId, ids),
                sends.current(workspaceId, ids),
                gate.requiringApproval(workspaceId, rows),
                newestCommands);
    }

    private Map<UUID, List<FeedbackCopy>> ownCopies(long workspaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return copies.findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(workspaceId, ids).stream()
                .collect(Collectors.groupingBy(FeedbackCopy::getFeedbackId));
    }

    /**
     * The card's revision and what the person can command now (CARD-COMMANDS § 11 G16). Nothing is allowed while a send
     * of the copy is pending or running, or a command is open, or on a replaced row: the revision that replaced it takes
     * its decisions. The card of a replaced practice-page feedback only takes the copy off the work and puts it back.
     */
    private FeedbackCardDTO withCommands(
            FeedbackCardDTO card,
            FeedbackCardCopyState state,
            @Nullable Feedback row,
            boolean replaced,
            long developerId,
            Facts facts) {
        var pending =
                row == null ? Optional.<CardCommand>empty() : commands.findPending(row.getWorkspaceId(), row.getId());
        boolean idle = row != null && pending.isEmpty() && facts.openSend(row).isEmpty();
        var allowed =
                row != null && idle ? offered(state, row, replaced, developerId, facts) : List.<CardCommandKind>of();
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
     * allows none: the revision that replaced it takes its decisions.
     */
    private List<CardCommandKind> offered(
            FeedbackCardCopyState state, Feedback row, boolean replaced, long developerId, Facts facts) {
        if (row.getState() == FeedbackState.REPLACED) return List.of();
        long workspaceId = row.getWorkspaceId();
        return switch (state) {
            // After a withdrawal, only a retraction that may still succeed is offered again, main's retry rule (G22).
            case POSTED ->
                !facts.withdrawn().contains(row.getId())
                                || facts.copies(row).stream()
                                        .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                                                && copy.getExternalRef() != null
                                                && copy.getReadback() == FeedbackCopyReadback.TRANSIENT)
                        ? List.of(CardCommandKind.WITHDRAW)
                        : List.of();
            // ADR 0122 decision 9: the exact words post on their own only in Automatic mode.
            // A newer review's copy of the same work and person takes the copy lane's next generation, so posting the
            // older words would supersede it (G26). A replaced card posts no words that never reached the work.
            case DEADLINE_PASSED ->
                !replaced
                                && !facts.approvalRequired().contains(row.getId())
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

    /** Each review's on-work feedback: its composed copy, or the one that composition withheld under its own ID. */
    private Map<UUID, Feedback> onWork(long workspaceId, List<UUID> reviewIds, long developerId) {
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
    private Map<UUID, Feedback> current(long workspaceId, long developerId, Collection<Feedback> rows) {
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

    /**
     * The rules of CARD-COMMANDS § 3.4 with § 11 G2, G3, G6 and G7, in order; the first that matches decides. A state
     * that {@link FeedbackState#VISIBLE_TO_DEVELOPER} keeps from the person reads as {@link #hidden}.
     */
    private Status status(Feedback row, long developerId, Facts facts) {
        var own = facts.copies(row);
        boolean posted = own.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED);
        // A copy still on the work reads as posted until it is retracted (G2).
        if (facts.withdrawn().contains(row.getId()) && !posted) {
            // The person's own withdrawal stays as the person saw it until the person decides again, also after an
            // admin's later withdrawal (G25).
            return FeedbackVisibilityService.lastBy(facts.decisions(row), developerId, WITHDRAW_OR_RESTORE)
                    .filter(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW)
                    .map(decision -> Status.timed(FeedbackCardCopyState.WITHDRAWN, decision.getDecidedAt()))
                    .orElseGet(() -> hidden(row, facts));
        }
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
                    .orElseGet(() -> hidden(row, facts));
        }
        FeedbackStopReason reason = row.getStopReason();
        return switch (row.getState()) {
            case READY ->
                started != null
                        ? Status.timed(FeedbackCardCopyState.POSTING, started)
                        // The deadline that the send stored until its first write; an approved copy's send, and a
                        // repair's, have none.
                        : Status.timed(
                                FeedbackCardCopyState.STAGED,
                                facts.openSend(row)
                                        .map(FeedbackSend::getExpiresAt)
                                        .orElse(null));
            case WITHHELD -> {
                if (reason == null || !FeedbackStopReason.PERSON_ACTIONABLE.contains(reason)) yield hidden(row, facts);
                yield reason == FeedbackStopReason.DEADLINE_PASSED
                        ? Status.of(FeedbackCardCopyState.DEADLINE_PASSED)
                        : new Status(FeedbackCardCopyState.WITHHELD, null, reason.name());
            }
            // An on-work send that fails sets no stop reason: readback proved the copy absent.
            case FAILED -> new Status(FeedbackCardCopyState.WITHHELD, null, "DELIVERY_FAILED");
            case AWAITING_APPROVAL, REJECTED, REPLACED, DELIVERED -> hidden(row, facts);
            case UNCONFIRMED -> throw new IllegalStateException("Read above: " + row.getState());
        };
    }

    private static Optional<FeedbackDecision> last(List<FeedbackDecision> newestFirst, FeedbackDecisionAction action) {
        return newestFirst.stream()
                .filter(decision -> decision.getAction() == action)
                .findFirst();
    }

    /**
     * A state that stays with the admins: a proposal, an admin's or a policy's decision. The card states only whether
     * a workspace admin approves the copy first (onboarding guideline 8, G12).
     */
    private static Status hidden(Feedback row, Facts facts) {
        return Status.of(
                facts.approvalRequired().contains(row.getId())
                        ? FeedbackCardCopyState.APPROVAL_REQUIRED
                        : FeedbackCardCopyState.NONE);
    }

    /** The card of the status, with the words and problems that the state shows. */
    private FeedbackCardDTO card(Feedback row, ItemRefDTO item, Status status, Facts facts) {
        var own = facts.copies(row);
        return switch (status.state()) {
            case NONE -> new FeedbackCardDTO.NoCopy(item);
            case APPROVAL_REQUIRED -> new FeedbackCardDTO.ApprovalRequired(item);
            case STAGED -> new FeedbackCardDTO.Staged(item, status.at(), words(row, own), problems(row));
            case POSTING, READBACK_FAILED ->
                // A send projects UNCONFIRMED only from a fenced copy, so a write start is there.
                new FeedbackCardDTO.WriteStarted(
                        status.state().name(),
                        item,
                        Objects.requireNonNull(status.at(), () -> "Unconfirmed " + row.getId() + " has no write."));
            case POSTED -> posted(row, item, own);
            case WITHDRAWN -> withdrawn(row, item, own, Objects.requireNonNull(status.at()));
            case DEADLINE_PASSED ->
                new FeedbackCardDTO.DeadlinePassed(item, missedWords(row, own, facts.incorrectCopies()));
            case WITHHELD -> new FeedbackCardDTO.Withheld(item, Objects.requireNonNull(status.reason()));
        };
    }

    private FeedbackCardDTO.Posted posted(Feedback row, ItemRefDTO item, List<FeedbackCopy> own) {
        var refs = own.stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.POSTED && copy.getPostedAt() != null)
                .map(copy -> new OwnFeedbackCopyRefDTO(
                        copy.getId(),
                        copy.getKind(),
                        copy.getExternalUrl(),
                        Objects.requireNonNull(copy.getPostedAt())))
                .toList();
        // A partial post has no delivery time of its own; its earliest copy went on the work first. The caller passes a
        // row with a posted copy.
        Instant postedAt = Stream.concat(
                        Stream.ofNullable(row.getDeliveredAt()),
                        refs.stream().map(OwnFeedbackCopyRefDTO::postedAt).sorted())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Posted feedback " + row.getId() + " has no time."));
        return new FeedbackCardDTO.Posted(item, postedAt, refs, problems(row));
    }

    /**
     * The person's withdrawal, with the words of the copies that it took off the work (F8). A copy that never started
     * its write never reached the work, and the summary is there only while its copy was.
     */
    private static FeedbackCardDTO withdrawn(Feedback row, ItemRefDTO item, List<FeedbackCopy> own, Instant at) {
        var reached = own.stream()
                .filter(copy -> REACHED_WORK.contains(copy.getState()))
                .toList();
        return new FeedbackCardDTO.Withdrawn(item, ownWords(row, reached), at, "PERSON");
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

    /** Whether the work takes a copy: a chat thread or a document has no copy on the work. */
    private boolean takesCopyOnWork(ItemKind kind) {
        return catalog.descriptorFor(kind)
                .map(descriptor -> descriptor.copyCapabilities().contains(CopyCapability.SUMMARY)
                        || descriptor.copyCapabilities().contains(CopyCapability.LINE_NOTE))
                .orElse(false);
    }

    private static EntityNotFoundException unknown(UUID feedbackId) {
        return new EntityNotFoundException("Feedback", feedbackId.toString());
    }
}
