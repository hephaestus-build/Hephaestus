package de.tum.cit.aet.hephaestus.mentor.integrations.slack.thread;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.work.spi.ThreadSourceLiveness;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class SlackThreadSourceLiveness implements ThreadSourceLiveness {

    private final SlackThreadRepository threadRepository;

    private final MessageTeams teams;

    public SlackThreadSourceLiveness(SlackThreadRepository threadRepository, MessageTeams teams) {
        this.teams = teams;
        this.threadRepository = threadRepository;
    }

    @Override
    public Set<Long> activeThreadIds(long workspaceId, Collection<Long> threadIds) {
        if (threadIds.isEmpty()) {
            return Set.of();
        }
        var team = teams.findUse(workspaceId).allowed().orElse(null);
        if (team == null || team.teamId().isBlank()) return Set.of();
        return new HashSet<>(threadRepository.findActiveThreadIds(
                workspaceId, team.connection().connectionId(), team.teamId(), threadIds));
    }
}
