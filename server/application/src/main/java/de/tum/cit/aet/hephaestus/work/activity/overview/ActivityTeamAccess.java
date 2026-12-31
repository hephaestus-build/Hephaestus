package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ToolPlaces;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Team;
import java.util.List;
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
    private final ScmPlaces places;

    /** A team that the reader may not see, or whose people they may not learn, answers like one that does not exist. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public @Nullable Team resolve(long workspaceId, @Nullable String team) {
        if (team == null) return null;
        var offered = SecurityUtils.getCurrentAccountId()
                .map(reader -> places.selectable(workspaceId, reader))
                .orElseGet(List::of)
                .stream()
                .filter(ScmPlaces.Selectable::peopleReadable)
                .map(ScmPlaces.Selectable::group)
                .toList();
        if (offered.stream().noneMatch(group -> group.key().equals(team)))
            throw new EntityNotFoundException("Team", team);
        var within = places.within(workspaceId, ToolPlaces.Group.withDescendants(offered, Set.of(team)));
        return new Team(within.accounts(), within.users());
    }
}
