package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamChoicePoints;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads the choice points of a team's discussions for the next post (V50). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamChoicePointReader implements TeamChoicePoints {

    private final TeamChoicePointRepository points;

    @Override
    @Transactional(readOnly = true)
    public List<Point> earlier(long workspaceId, UUID teamId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return List.of();
        return points.findEarlier(workspaceId, teamId, reviewIds);
    }
}
