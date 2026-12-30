package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Team;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** A team narrows an existing read. Only current account links can carry membership to another tool. */
@Service
@RequiredArgsConstructor
public class ActivityTeamAccess {
    private final ActivityPeopleService people;
    private final ActivityPeopleQueryRepository queries;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public @Nullable Team resolve(long workspaceId, @Nullable String team) {
        if (team == null) return null;
        return members(queries, workspaceId, people.filters(workspaceId).descendants(team));
    }

    static Team members(ActivityPeopleQueryRepository queries, long workspaceId, Set<Long> teams) {
        var actors = new HashSet<Long>();
        var accounts = new HashSet<Long>();
        for (var member : queries.teamActors(workspaceId, teams)) {
            actors.add(member.direct());
            if (member.account() != null) accounts.add(member.account());
            if (member.peer() != null) actors.add(member.peer());
        }
        return new Team(accounts, actors, teams);
    }
}
