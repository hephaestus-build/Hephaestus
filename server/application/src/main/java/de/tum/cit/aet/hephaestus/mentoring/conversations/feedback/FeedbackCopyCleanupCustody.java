package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FeedbackCopyCleanupCustody {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final AgentActions actions;
    private final WorkItems work;
    private final RegisteredItemLabels labels;
    private final Optional<UnresolvedCopyChecks> checks;

    /**
     * Refuses a person's erasure while a copy of one of these feedback may still be written: its write started, it
     * never posted, and no readback proved it absent. A conversation copy whose receipt settled it passes, also
     * unconfirmed, as a posted one does: its turn ended, so nothing writes it any more. Each caller then treats it as a
     * posted conversation copy. The person erasure redacts the answers of its turn and its admission decides whether a Slack reply needs an
     * administrator's removal first (#5440). A claim that no receipt settled yet still refuses (#5449). An edit of a
     * comment that Hephaestus posted passes too, also when no read can prove the edit: the copy names that comment,
     * which holds the old or the new words, so the caller treats it as a posted copy.
     * A refusal starts the check of every copy that it met ({@link #check}).
     *
     * <p>A copy that a readback could not settle ({@link #unansweredWork}) passes here only. The erasure lists it, and an
     * administrator decided about it before the erasure started. {@link #release} still refuses it, because nobody
     * decides about a copy in retention.
     */
    @Transactional
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        refuseUnacknowledged(workspaceId, feedbackIds, true);
    }

    /** {@link #requireAcknowledged} for the feedback of these copies. */
    @Transactional
    public void requireAcknowledgedCopies(long workspaceId, Collection<UUID> copyIds) {
        refuseUnacknowledged(workspaceId, copies.feedbackIdsOfCopies(workspaceId, copyIds.toArray(UUID[]::new)), true);
    }

    /**
     * Refuses a purge of the workspace while an answer in a conversation has no receipt, or while an attempt may write a
     * comment now. Nobody decides about an unresolved comment in a purge, so one that nobody writes does not stop it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNoneRunning(long workspaceId) {
        refuseRunning(workspaceId);
    }

    private void refuseRunning(long workspaceId) {
        for (var one : unresolvedOf(workspaceId)) {
            if (one.answer())
                throw unresolvedCopy(workspaceId, one.review(), one.feedback().toString(), one.copy(), one.kind());
            if (running(workspaceId, one.feedback()))
                throw new PersonDataCopyUnresolved(
                        "Hephaestus is writing or checking a comment on the work of feedback " + one.feedback()
                                + " (workspace " + workspaceId + "). Try again in a few minutes.",
                        unresolvedCopy(workspaceId, one.review(), one.feedback().toString(), one.copy(), one.kind())
                                .copies());
        }
    }

    private boolean running(long workspaceId, UUID feedbackId) {
        return actions.newestWithKeyPrefix(workspaceId, FeedbackSendQueue.ownerPrefix(feedbackId))
                .filter(send -> send.state() == ActionState.EXECUTING)
                .isPresent();
    }

    /** The feedback whose comment may be on the work, and no receipt and no readback settled it. */
    @Transactional
    public Set<UUID> unsettledComments(long workspaceId) {
        return unresolvedOf(workspaceId).stream()
                .filter(one -> !one.answer())
                .map(Unresolved::feedback)
                .collect(Collectors.toSet());
    }

    /**
     * Queues the check of these unsettled comments at once, where {@link #check} waits for the end of a transaction.
     *
     * @return the start of the outbox keys that the checks have
     */
    public List<String> checkNow(long workspaceId, Collection<UUID> unsettled) {
        checks.ifPresent(started -> unsettled.forEach(id -> started.check(workspaceId, id)));
        return unsettled.stream().map(FeedbackSendQueue::ownerPrefix).toList();
    }

    /** {@link #release} for a purge of the workspace, which deletes the unsettled comments with the rest. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseWorkspace(long workspaceId) {
        refuseRunning(workspaceId);
        ErasedFeedbackWrites.release(actions, workspaceId, feedback.idsOfWorkspace(workspaceId));
    }

    private List<Unresolved> unresolvedOf(long workspaceId) {
        var all = feedback.idsOfWorkspace(workspaceId).toArray(UUID[]::new);
        return unresolved(workspaceId, copies.writeFencedFeedbackIds(workspaceId, all));
    }

    /**
     * Asks the provider about the unresolved copies of these feedback, once the caller's transaction has ended. It does
     * nothing where no server role runs, and nothing for an answer in a conversation, which settles with its turn.
     */
    public void check(long workspaceId, Collection<UUID> feedbackIds) {
        checks.ifPresent(started -> started.start(workspaceId, List.copyOf(feedbackIds)));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseSelected(long workspaceId, Collection<UUID> selected) {
        return copies.erase(workspaceId, selected, true);
    }

    private void refuseUnacknowledged(long workspaceId, Collection<UUID> feedbackIds, boolean passUnanswered) {
        var waiting = unresolved(workspaceId, feedbackIds).stream()
                .filter(one ->
                        !(passUnanswered && UnresolvedCopyChecks.unanswered(actions, workspaceId, one.feedback())))
                .toList();
        if (waiting.isEmpty()) return;
        check(workspaceId, waiting.stream().map(Unresolved::feedback).distinct().toList());
        var first = waiting.getFirst();
        throw unresolvedCopy(workspaceId, first.review(), first.feedback().toString(), first.copy(), first.kind());
    }

    private record Unresolved(UUID feedback, String review, String copy, FeedbackCopyKind kind) {
        /** Whether the copy is in an answer of a conversation, and not a comment on the work. */
        boolean answer() {
            return kind == FeedbackCopyKind.CHAT_TURN;
        }
    }

    /** Locks the feedback in the order of its ids, then its copies. */
    private List<Unresolved> unresolved(long workspaceId, Collection<UUID> feedbackIds) {
        var unresolved = new ArrayList<Unresolved>();
        for (UUID id : feedbackIds.stream()
                .sorted(Comparator.comparing(UUID::toString))
                .toList()) {
            var row = feedback.lockByIdAndWorkspaceId(id, workspaceId);
            if (row.isEmpty()) continue;
            for (var copy : copies.lockByFeedbackId(workspaceId, id)) {
                // A copy that readback proved absent needs no cleanup, whether it failed or was then withheld.
                boolean absent =
                        (copy.getState() == FeedbackCopyState.FAILED || copy.getState() == FeedbackCopyState.WITHHELD)
                                && copy.getReadback() == FeedbackCopyReadback.ABSENT;
                // A receipt that did not post the copy always records why; a claim leaves last_error empty.
                boolean settledConversationCopy =
                        copy.getKind() == FeedbackCopyKind.CHAT_TURN && copy.getLastError() != null;
                if (!absent
                        && !settledConversationCopy
                        && copy.getPostedAt() == null
                        && copy.getEditedRef() == null
                        && (copy.getWriteStartedAt() != null || copy.getState() == FeedbackCopyState.WRITE_STARTED)) {
                    unresolved.add(new Unresolved(
                            id, String.valueOf(row.get().getReviewId()), String.valueOf(copy.getId()), copy.getKind()));
                }
            }
        }
        return unresolved;
    }

    /**
     * Those of these feedback whose last readback ended without an answer, each with the address of its work. The
     * address is empty when Hephaestus no longer knows one. A new check of such a feedback removes it from here while
     * it runs.
     */
    @Transactional
    public Map<UUID, String> unansweredWork(long workspaceId, Collection<UUID> feedbackIds) {
        var unanswered = new HashSet<UUID>();
        for (UUID id : feedbackIds) if (UnresolvedCopyChecks.unanswered(actions, workspaceId, id)) unanswered.add(id);
        if (unanswered.isEmpty()) return Map.of();
        var rows = feedback.findByWorkspaceIdAndIdIn(workspaceId, unanswered);
        var urls = urls(
                workspaceId,
                rows.stream().map(Feedback::getItemId).filter(Objects::nonNull).collect(Collectors.toSet()));
        return rows.stream()
                .collect(Collectors.toMap(
                        Feedback::getId, row -> row.getItemId() == null ? "" : urls.getOrDefault(row.getItemId(), "")));
    }

    private Map<Long, String> urls(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        var items = work.items(workspaceId, itemIds).stream()
                .map(row -> new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId()))
                .toList();
        var urls = new HashMap<Long, String>();
        labels.labels(workspaceId, items).forEach((id, label) -> {
            if (label.url() != null) urls.put(id, label.url());
        });
        return urls;
    }

    /**
     * {@link #requireAcknowledged} for a caller that deletes these feedback in the same transaction: it also ends the
     * hold that their uncertain writes have on later sends to the same work.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(long workspaceId, Collection<UUID> feedbackIds) {
        refuseUnacknowledged(workspaceId, feedbackIds, false);
        ErasedFeedbackWrites.release(actions, workspaceId, feedbackIds);
    }

    /**
     * The refusal for a copy whose provider write started and that no receipt settled. Every caller that waits for such
     * a copy gives this text: it names the copy and what settles it, the delivery check for a copy on the work and the
     * turn's receipt for an answer. A person erasure lists the copy by {@link #unresolvedLocator}.
     */
    public static PersonDataCopyUnresolved unresolvedCopy(
            long workspaceId,
            @Nullable String reviewId,
            String feedbackId,
            String copyId,
            @Nullable FeedbackCopyKind kind) {
        String copy = "Feedback copy " + copyId + " of feedback " + feedbackId
                + (reviewId == null ? "" : " in review " + reviewId) + " (workspace " + workspaceId + ")";
        return new PersonDataCopyUnresolved(
                kind == FeedbackCopyKind.CHAT_TURN
                        ? copy + " is in an answer of Hephaestus that has no receipt yet."
                                + " Try again when the answer's turn has ended and its receipt settled the copy."
                        : copy + " has an unresolved provider write."
                                + " Hephaestus checks the work for the comment one time by itself, which can take more than"
                                + " one hour. Try again after that. If the write is still unresolved then, open that"
                                + " feedback and select Check delivery.",
                List.of(new ExternalDelivery(workspaceId, unresolvedLocator(feedbackId, copyId, kind))));
    }

    /** How the person data request page lists a copy whose provider write is unresolved. */
    public static String unresolvedLocator(String feedbackId, String copyId, @Nullable FeedbackCopyKind kind) {
        return "Feedback copy " + copyId + " of feedback " + feedbackId
                + (kind == FeedbackCopyKind.CHAT_TURN
                        ? ": an answer without a receipt. Wait until its turn has ended."
                        : ": unresolved provider write. Hephaestus checks it after the erasure starts.");
    }

    /**
     * How the person data request page lists a copy that a readback could not settle. The page reads this form: it says
     * that a comment may be on the work, and links it.
     */
    static String unansweredLocator(UUID copyId, String work) {
        return "feedback-copy:" + copyId + (work.isEmpty() ? "" : "?on=" + work);
    }
}
