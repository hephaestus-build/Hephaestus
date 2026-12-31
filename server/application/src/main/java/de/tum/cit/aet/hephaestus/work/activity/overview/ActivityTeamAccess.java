package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Team;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** A team narrows an existing read. Only current account links can carry membership to another tool. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ActivityTeamAccess {
    private final ActivityPeopleService people;
    private final ScmPlaces places;

    /** @param keys the chosen place and every place inside it */
    record Chosen(Set<String> keys, ScmPlaces.Within within) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public @Nullable Team resolve(long workspaceId, @Nullable String team) {
        var chosen = team == null ? null : chosen(people.filters(workspaceId), team);
        return chosen == null
                ? null
                : new Team(chosen.within().accounts(), chosen.within().users());
    }

    @Nullable
    Chosen chosen(ActivityFilters filters, @Nullable String team) {
        if (team == null) return null;
        var keys = filters.withDescendants(team);
        return new Chosen(keys, places.within(filters.workspaceId(), keys));
    }
}
