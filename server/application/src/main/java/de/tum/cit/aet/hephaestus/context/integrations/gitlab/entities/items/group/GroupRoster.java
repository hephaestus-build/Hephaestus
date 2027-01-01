package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ToolOrganizationRoster;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whom a connected group makes a member, as other code asks for it. The rule is that of {@link GroupRosterQueries}. */
@Component
@RequiredArgsConstructor
class GroupRoster implements ToolOrganizationRoster {
    private final GroupRepository groups;
    private final GroupRosterQueries rosters;

    @Override
    public Set<Long> people(long connectionId, long serverId, long accountId) {
        return groups.findByConnectionIdAndServerIdAndNativeId(connectionId, serverId, accountId).stream()
                .flatMap(group -> rosters.roster(group.getId()).stream())
                .map(GroupRosterQueries.Entry::userId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
