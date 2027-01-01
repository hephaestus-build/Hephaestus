package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether the feedback of a board review is still to come. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OpenBoardFeedback {
    private final ReviewFeedbackRepository records;

    /** Which of {@code reviewIds} still wait for their board feedback. */
    public Set<UUID> among(long workspaceId, Collection<UUID> reviewIds) {
        return records.findOpen(workspaceId, reviewIds, ReviewFeedbackAudience.BOARD, ReviewFeedbackState.OPEN);
    }

    /** The reviews whose board feedback was already due at {@code before}. The caller binds the workspace. */
    public List<UUID> dueSince(long workspaceId, Instant before) {
        return records.findOpenBoardsBefore(workspaceId, before);
    }
}
