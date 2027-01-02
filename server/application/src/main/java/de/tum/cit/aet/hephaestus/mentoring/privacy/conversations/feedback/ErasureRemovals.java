package de.tum.cit.aet.hephaestus.mentoring.privacy.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.RestingComment;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Takes back the comments that rest on the work of a person who is being erased. The erasure waits for the end of each
 * removal, and an administrator gets the place of a comment that could not be removed.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ErasureRemovals {
    private final CommentRemovals removals;
    private final IntegrationActions actions;
    private final ItemSends sends;
    private final Clock clock;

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
