package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.declared.ActionOutcome;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions.Proposed;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions.Written;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.FeedbackPlanDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Takes a comment of the work session off the work because the author of the work wants that. The server does it itself:
 * no session decides about it, and the work session reads it as news. The caller checks who asks.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AuthorRemovals {
    private static final String OPERATION = "author-removal";

    private final ItemPlans plans;
    private final CommentRemovals removals;
    private final DeclaredActions actions;
    private final OutboundEgressGuard egress;
    private final Clock clock;

    /** @param key the send that wrote the comment, also for an entry that an edit of the comment told */
    record Shown(String key, Removal state) {}

    /** What the author can do about the comment of each entry, or what became of their request. */
    @Transactional(readOnly = true)
    public Map<EntryKey, Shown> shown(long workspaceId, long itemId) {
        var comments = removals.of(workspaceId, itemId);
        var written = actions.written(workspaceId, comments.told().values());
        Map<EntryKey, Shown> shown = new LinkedHashMap<>();
        comments.told().forEach((entry, told) -> {
            var comment = written.get(told);
            if (comment == null) return;
            var state = state(comment, comments.asked().get(entry));
            if (state != null) shown.put(entry, new Shown(comment.key(), state));
        });
        return shown;
    }

    private @Nullable Removal state(Written comment, @Nullable Intent asked) {
        if (comment.outcome() == ActionOutcome.REMOVED) return Removal.REMOVED;
        if (asked != null)
            switch (asked.state()) {
                case CONFIRMED -> {
                    return Removal.REMOVED;
                }
                case SAVED, ATTEMPTING, UNCERTAIN -> {
                    return egress.deliveryAllowed(OPERATION) ? Removal.ASKED : Removal.HELD;
                }
                case FAILED, NOT_ATTEMPTED -> {
                    return Removal.FAILED;
                }
            }
        return comment.removable() ? Removal.AVAILABLE : null;
    }

    /**
     * Asks for the removal of one comment, with everything that it says. A second request changes nothing while the
     * first one runs and after it is done. After a failed one it tries again.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ask(long workspaceId, long itemId, String key) {
        // Two requests can come at once. The second waits here, and then it sees the first.
        var _ = plans.hold(workspaceId, itemId);
        var comments = removals.of(workspaceId, itemId);
        var written = actions.written(workspaceId, comments.told().values());
        List<EntryKey> covers = comments.told().entrySet().stream()
                .filter(told -> {
                    var comment = written.get(told.getValue());
                    return comment != null && comment.key().equals(key);
                })
                .map(Map.Entry::getKey)
                .toList();
        if (covers.isEmpty()) throw new EntityNotFoundException("Comment", key);
        boolean runsOrDone = written.values().stream()
                        .anyMatch(comment -> comment.key().equals(key) && comment.outcome() == ActionOutcome.REMOVED)
                || covers.stream()
                        .map(comments.asked()::get)
                        .filter(Objects::nonNull)
                        .anyMatch(asked ->
                                asked.state() != Intent.State.FAILED && asked.state() != Intent.State.NOT_ATTEMPTED);
        if (runsOrDone) return;
        if (!(actions.takeBack(workspaceId, key, clock.instant()) instanceof Proposed.Accepted removal))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Hephaestus cannot remove this comment. Delete it where it was posted.");
        if (!removals.save(workspaceId, itemId, removal.key(), covers))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Hephaestus is changing this comment. Try again in a minute.");
    }
}
