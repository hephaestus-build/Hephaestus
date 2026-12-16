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
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.CardCommandDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CardProblemDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CopyNoteDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CopyWordsDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackCopyRefDTO;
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
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
        // The predicate of the practice page's own read (findReadablePracticePage), so the card exists for its cards.
        var page = feedback.findShown(feedbackId, workspaceId)
                .filter(row -> row.getDeveloperId() == developerId
                        && row.getDestination() == FeedbackDestination.PRACTICE_PAGE
                        && (row.getState() == FeedbackState.READY || row.getState() == FeedbackState.DELIVERED))
                .orElseThrow(() -> unknown(feedbackId));
        // A practice-page feedback names no item: its review does.
        long itemId = feedback.findReviewItemId(workspaceId, page.getReviewId()).orElseThrow(() -> unknown(feedbackId));
        var item = items.referenced(workspaceId, List.of(itemId)).get(itemId);
        if (item == null || !takesCopyOnWork(item.ref().kind())) throw unknown(feedbackId);
        // The authorized page fixes the workspace for this read and any command on the card.
        owners.ofWorkspaceJob(page.getWorkspaceId());
        var row = onWork(workspaceId, page.getReviewId(), developerId)
                .flatMap(this::current)
                .orElse(null);
        FeedbackCardDTO card =
                row == null ? new FeedbackCardDTO.NoCopy(item.reference()) : card(row, item.reference(), developerId);
        return new Read(withCommands(card, row, developerId), developerId, row);
    }

    /**
     * The card's revision and what the person can command now (CARD-COMMANDS § 11 G16). Nothing is allowed while a send
     * of the copy is pending or running, or a command is open, or on a replaced row: the revision that replaced it takes
     * its decisions.
     */
    private FeedbackCardDTO withCommands(FeedbackCardDTO card, @Nullable Feedback row, long developerId) {
        var pending =
                row == null ? Optional.<CardCommand>empty() : commands.findPending(row.getWorkspaceId(), row.getId());
        boolean idle = row != null
                && pending.isEmpty()
                && sends.current(row.getWorkspaceId(), row.getId())
                        .filter(send -> send.getState() != FeedbackSendState.DONE)
                        .isEmpty();
        var allowed = row != null && idle && row.getState() != FeedbackState.REPLACED
                ? allowed(card, row, developerId)
                : List.<CardCommandKind>of();
        // Only what the card shows, so the revision of a hidden card keeps an admin's decision from the person (G21).
        String revision = revision(String.join(
                "|",
                card.toString(),
                allowed.toString(),
                pending.map(command -> command.getOperationId().toString()).orElse("")));
        return card.withCommands(
                revision, allowed, pending.map(CardCommandDTO::of).orElse(null));
    }

    /** The command that each card allows while nothing runs on its copy (§ 4.3, § 11 G15, G22 and G25). */
    private List<CardCommandKind> allowed(FeedbackCardDTO card, Feedback row, long developerId) {
        long workspaceId = row.getWorkspaceId();
        return switch (card) {
            // After a withdrawal, only a retraction that may still succeed is offered again, main's retry rule (G22).
            case FeedbackCardDTO.Posted _ ->
                !visibility.withdrawn(workspaceId, row.getId())
                                || ownCopies(row).stream()
                                        .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                                                && copy.getExternalRef() != null
                                                && copy.getReadback() == FeedbackCopyReadback.TRANSIENT)
                        ? List.of(CardCommandKind.WITHDRAW)
                        : List.of();
            // ADR 0122 decision 9: the exact words post on their own only in Automatic mode.
            // A newer review's copy of the same work and person takes the copy lane's next generation, so posting the
            // older words would supersede it (G26).
            case FeedbackCardDTO.DeadlinePassed _ ->
                !gate.requiresApproval(row)
                                && feedback.findSuperseding(workspaceId, row.getId(), row.getDeveloperId())
                                        .isEmpty()
                        ? List.of(CardCommandKind.POST_EXACT)
                        : List.of();
            // The person undoes only their own withdrawals, never an admin's, before or after theirs (G25).
            case FeedbackCardDTO.Withdrawn _ ->
                visibility.onlyOwnWithdrawals(workspaceId, row.getId(), developerId) && restorable(row)
                        ? List.of(CardCommandKind.POST_EXACT)
                        : List.of();
            default -> List.of();
        };
    }

    /**
     * Whether main's restore can put a retracted copy back, G22's rule for a restore. It restores a copy on no result
     * marked incorrect, and sends only for one. A copy whose restore failed for good, such as one that the provider no
     * longer has, stays retracted, and so does every copy once the policy found that the work moved on.
     */
    private boolean restorable(Feedback row) {
        var egress = row.getChecks().get(FeedbackCheckStage.EGRESS);
        if (egress != null
                && egress.checks().stream()
                        .anyMatch(
                                check -> !check.allowed() && FeedbackStopReason.WORK_MOVED_ON.contains(check.reason())))
            return false;
        var incorrect = copies.incorrectCopyIds(row.getWorkspaceId(), row.getId());
        return ownCopies(row).stream()
                .anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED
                        && !incorrect.contains(copy.getId())
                        && (copy.getLastError() == null || copy.getReadback() == FeedbackCopyReadback.TRANSIENT));
    }

    private static String revision(String facts) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(facts.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    /** The review's on-work feedback: its composed copy, or the one that composition withheld under its own ID. */
    private Optional<Feedback> onWork(long workspaceId, UUID reviewId, long developerId) {
        return feedback.findByIdAndWorkspaceId(FeedbackIds.onWork(workspaceId, reviewId, developerId), workspaceId)
                .or(() -> feedback.findNewestOnWork(
                        workspaceId,
                        reviewId,
                        developerId,
                        FeedbackStopReason.PERSON_ACTIONABLE.stream()
                                .map(Enum::name)
                                .toList()));
    }

    /**
     * The row whose copy the card reads (CARD-COMMANDS § 11 G4 and G6). A repair's edit replaces a posted copy in place,
     * and the card reads the newest edit. A newer send of the same work and person replaces a copy before its first
     * write, and the card reads the on-work feedback whose send did (G6); without one, the card has no copy.
     */
    private Optional<Feedback> current(Feedback row) {
        Feedback current = row;
        // Each step goes to a higher generation, so no row comes back; the set ends the walk on any rows all the same.
        Set<UUID> visited = new HashSet<>();
        while (current.getState() == FeedbackState.REPLACED) {
            if (!visited.add(current.getId())) return Optional.empty();
            var replaced = current;
            var edit = feedback.findNewestEdit(replaced.getWorkspaceId(), replaced.getId());
            if (edit.isPresent()) {
                current = edit.get();
            } else if (ownCopies(replaced).stream().anyMatch(copy -> copy.getPostedAt() != null)) {
                return Optional.of(replaced);
            } else {
                var newer = feedback.findSuperseding(
                        replaced.getWorkspaceId(), replaced.getId(), replaced.getDeveloperId());
                if (newer.isEmpty()) return Optional.empty();
                current = newer.get();
            }
        }
        return Optional.of(current);
    }

    /**
     * The rules of CARD-COMMANDS § 3.4 with § 11 G2, G3, G6 and G7, in order; the first that matches decides. A state
     * that {@link FeedbackState#VISIBLE_TO_DEVELOPER} keeps from the person reads as {@link #hidden}.
     */
    private FeedbackCardDTO card(Feedback row, ItemRefDTO item, long developerId) {
        var own = ownCopies(row);
        var posted = own.stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.POSTED)
                .toList();
        // A copy still on the work reads as posted until it is retracted (G2).
        if (visibility.withdrawn(row.getWorkspaceId(), row.getId()) && posted.isEmpty()) {
            // The person's own withdrawal stays as the person saw it until the person decides again, also after an
            // admin's later withdrawal (G25).
            return visibility
                    .lastBy(row.getWorkspaceId(), row.getId(), developerId, WITHDRAW_OR_RESTORE)
                    .filter(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW)
                    .map(decision -> withdrawn(row, item, own, decision))
                    .orElseGet(() -> hidden(row, item));
        }
        Optional<Instant> started = own.stream()
                .map(FeedbackCopy::getWriteStartedAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder());
        if (row.getState() == FeedbackState.UNCONFIRMED) {
            // The send projects UNCONFIRMED only from a fenced copy, so a write start is there.
            return new FeedbackCardDTO.WriteStarted(
                    running(row) ? "POSTING" : "READBACK_FAILED",
                    item,
                    started.orElseThrow(
                            () -> new IllegalStateException("Unconfirmed " + row.getId() + " has no write.")));
        }
        if (!posted.isEmpty()) return posted(row, item, posted);
        // A restore of retracted copies: it posts while its send runs; once it ends, the withdrawal it undid stands.
        // A send restores only a copy that rests on no result marked incorrect, the corrector's own rule.
        if (own.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED)) {
            var incorrect = copies.incorrectCopyIds(row.getWorkspaceId(), row.getId());
            var restore = sends.current(row.getWorkspaceId(), row.getId())
                    .filter(send -> send.getState() != FeedbackSendState.DONE)
                    .filter(send -> own.stream()
                            .anyMatch(copy -> copy.getState() == FeedbackCopyState.RETRACTED
                                    && !incorrect.contains(copy.getId())));
            if (restore.isPresent()) {
                // No copy records when a restore wrote. A send that was already running takes the restore over, so
                // the card states the later of its queue time and the restore decision (G11).
                Instant queued = restore.get().getCreatedAt();
                Instant restoredAt = visibility
                        .last(row.getWorkspaceId(), row.getId(), FeedbackDecisionAction.RESTORE)
                        .map(FeedbackDecision::getDecidedAt)
                        .filter(queued::isBefore)
                        .orElse(queued);
                return new FeedbackCardDTO.WriteStarted("POSTING", item, restoredAt);
            }
            return visibility
                    .last(row.getWorkspaceId(), row.getId(), FeedbackDecisionAction.WITHDRAW)
                    .filter(decision -> Objects.equals(decision.getActorAccountId(), developerId))
                    .map(decision -> withdrawn(row, item, own, decision))
                    .orElseGet(() -> hidden(row, item));
        }
        FeedbackStopReason reason = row.getStopReason();
        return switch (row.getState()) {
            case READY ->
                started.isPresent()
                        ? new FeedbackCardDTO.WriteStarted("POSTING", item, started.get())
                        : new FeedbackCardDTO.Staged(item, deadline(row), words(row, own), problems(row));
            case WITHHELD -> {
                if (reason == null || !FeedbackStopReason.PERSON_ACTIONABLE.contains(reason)) yield hidden(row, item);
                yield reason == FeedbackStopReason.DEADLINE_PASSED
                        ? new FeedbackCardDTO.DeadlinePassed(item, missedWords(row, own))
                        : new FeedbackCardDTO.Withheld(item, reason.name());
            }
            // An on-work send that fails sets no stop reason: readback proved the copy absent.
            case FAILED -> new FeedbackCardDTO.Withheld(item, "DELIVERY_FAILED");
            case AWAITING_APPROVAL, REJECTED, REPLACED, DELIVERED -> hidden(row, item);
            case UNCONFIRMED -> throw new IllegalStateException("Read above: " + row.getState());
        };
    }

    /**
     * A state that stays with the admins: a proposal, an admin's or a policy's decision. The card states only whether
     * a workspace admin approves the copy first (onboarding guideline 8, G12).
     */
    private FeedbackCardDTO hidden(Feedback row, ItemRefDTO item) {
        return gate.requiresApproval(row)
                ? new FeedbackCardDTO.ApprovalRequired(item)
                : new FeedbackCardDTO.NoCopy(item);
    }

    /** Whether a send of the copy is pending or running. */
    private boolean running(Feedback row) {
        return sends.current(row.getWorkspaceId(), row.getId())
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .isPresent();
    }

    private List<FeedbackCopy> ownCopies(Feedback row) {
        return copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(row.getWorkspaceId(), row.getId());
    }

    private FeedbackCardDTO.Posted posted(Feedback row, ItemRefDTO item, List<FeedbackCopy> posted) {
        var refs = posted.stream()
                .filter(copy -> copy.getPostedAt() != null)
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

    /** The deadline that the send stored until its first write; an approved copy's send, and a repair's, have none. */
    private @Nullable Instant deadline(Feedback row) {
        return sends.current(row.getWorkspaceId(), row.getId())
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .map(FeedbackSend::getExpiresAt)
                .orElse(null);
    }

    /**
     * The person's withdrawal, with the words of the copies that it took off the work (F8). A copy that never started
     * its write never reached the work, and the summary is there only while its copy was.
     */
    private static FeedbackCardDTO withdrawn(
            Feedback row, ItemRefDTO item, List<FeedbackCopy> own, FeedbackDecision decision) {
        var reached = own.stream()
                .filter(copy -> REACHED_WORK.contains(copy.getState()))
                .toList();
        return new FeedbackCardDTO.Withdrawn(item, ownWords(row, reached), decision.getDecidedAt(), "PERSON");
    }

    /**
     * The words that {@code POST_EXACT} posts: the copies that missed the deadline before their first write, on no
     * result marked incorrect ({@link FeedbackCopyRepository#planMissed}).
     */
    private CopyWordsDTO missedWords(Feedback row, List<FeedbackCopy> own) {
        var incorrect = copies.incorrectCopyIds(row.getWorkspaceId(), row.getId());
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
