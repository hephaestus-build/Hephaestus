package de.tum.cit.aet.hephaestus.mentoring.privacy.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.RestingComment;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.WorkForgotten;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Takes back the comments that rest on the work of a person who is being erased, or on something that Hephaestus forgets, such
 * as a deleted Slack message. An erasure waits for the end of each removal, and an administrator gets the place of a
 * comment that could not be removed.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ErasureRemovals {
    private final CommentRemovals removals;
    private final IntegrationActions actions;
    private final ItemSends sends;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;

    /** A comment that is still on its way goes after the tool confirmed it: the publication stays open until then. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void remove(WorkForgotten gone) {
        long workspace = gone.workspaceId();
        boolean onItsWay = Objects.requireNonNull(transactions.execute(_ -> {
            sends.holdWorkspace(workspace);
            boolean waits = false;
            for (var comment : removals.restingOn(workspace, gone.items(), gone.to())) {
                if (comment.receipt() == null) waits = true;
                else
                    events.publishEvent(
                            new RestingComment(UUID.randomUUID(), workspace, comment.itemId(), comment.receipt()));
            }
            return waits;
        }));
        if (onItsWay) throw new ConcurrencyFailureException("A comment that must go is still on its way");
    }

    @ApplicationModuleListener
    public void remove(RestingComment comment) {
        long workspace = comment.workspaceId();
        long item = comment.itemId();
        sends.holdWorkspace(workspace);
        String key = "erasure:" + comment.id();
        if (!removals.saveErasure(workspace, item, key, comment.receipt())) return;
        switch (actions.takeBack(workspace, Long.toString(item), comment.receipt(), key, clock.instant())) {
            case QUEUED -> {}
            case GONE -> sends.receipt(workspace, item, key, comment.receipt(), List.of());
            case IMPOSSIBLE -> sends.notAttempted(workspace, item, key, "Hephaestus cannot remove it");
        }
    }
}
