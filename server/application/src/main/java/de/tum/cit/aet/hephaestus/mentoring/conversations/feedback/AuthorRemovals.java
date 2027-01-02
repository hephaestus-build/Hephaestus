package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions.TakeBack;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDeliveriesDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Takes a comment of the shared session off the work because the author of the work wants that. The server does it itself:
 * no session decides about it, and the shared session reads it as news. The caller checks who asks.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AuthorRemovals {
    private final ItemPlans plans;
    private final ItemSends sends;
    private final CommentRemovals removals;
    private final IntegrationActions actions;
    private final OutboundEgressGuard egress;
    private final Clock clock;

    /** @param key the send that wrote the comment, also for an entry that an edit of the comment told */
    record Shown(String key, Removal state) {}

    /** What the author can do about the comment of each entry, or what became of their request. */
    @Transactional(readOnly = true)
    public Map<EntryKey, Shown> shown(long workspaceId, long itemId) {
        var comments = removals.of(workspaceId, itemId);
        var removable = actions.removable(workspaceId, Long.toString(itemId));
        Map<String, String> writers = new LinkedHashMap<>();
        // The oldest send of a comment wrote it. Each later one changed it.
        comments.receipts().forEach((send, comment) -> writers.putIfAbsent(comment, send));
        Map<EntryKey, Shown> shown = new LinkedHashMap<>();
        comments.told().forEach((entry, told) -> {
            String comment = comments.receipts().get(told);
            String key = comment == null ? null : writers.get(comment);
            if (comment == null || key == null) return;
            var state = comments.gone().contains(comment)
                    ? Removal.REMOVED
                    : state(removable.contains(comment), comments.asked().get(comment));
            if (state != null) shown.put(entry, new Shown(key, state));
        });
        return shown;
    }

    private @Nullable Removal state(boolean removable, @Nullable Intent asked) {
        if (asked == null) return removable ? Removal.AVAILABLE : null;
        return switch (asked.state()) {
            case CONFIRMED -> Removal.REMOVED;
            case SAVED, ATTEMPTING, UNCERTAIN -> egress.deliveryAllowed("remove") ? Removal.ASKED : Removal.HELD;
            case FAILED, NOT_ATTEMPTED -> Removal.FAILED;
        };
    }

    /**
     * Asks for the removal of one comment, with everything that it says. A second request changes nothing while the
     * first one runs and after it is done. After a failed one it tries again.
     *
     * @param key a send that wrote or changed the comment
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ask(long workspaceId, long itemId, String key) {
        // Two requests can come at once. The second waits here, and then it sees the first.
        var _ = plans.hold(workspaceId, itemId);
        var comments = removals.of(workspaceId, itemId);
        String comment = comments.receipts().get(key);
        List<EntryKey> covers = comments.told().entrySet().stream()
                .filter(told ->
                        comment != null && comment.equals(comments.receipts().get(told.getValue())))
                .map(Map.Entry::getKey)
                .toList();
        if (comment == null || covers.isEmpty()) throw new EntityNotFoundException("Comment", key);
        Intent asked = comments.asked().get(comment);
        boolean failed =
                asked != null && (asked.state() == Intent.State.FAILED || asked.state() == Intent.State.NOT_ATTEMPTED);
        if (comments.gone().contains(comment) || (asked != null && !failed)) return;
        String removal = "author-removal:" + UUID.randomUUID();
        if (!removals.save(workspaceId, itemId, removal, covers))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Hephaestus is changing this comment. Try again in a minute.");
        TakeBack answer = actions.takeBack(workspaceId, Long.toString(itemId), comment, removal, clock.instant());
        switch (answer) {
            case QUEUED -> {}
            case GONE -> sends.receipt(workspaceId, itemId, removal, comment, List.of());
            case IMPOSSIBLE ->
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Hephaestus cannot remove this comment. Delete it where it was posted.");
        }
    }
}
