package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.work.scm.workspace.ToolOrganizationRoster;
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
    public Set<Long> people(long connectionId, long providerId, long accountId) {
        return groups.findByConnectionIdAndProviderIdAndNativeId(connectionId, providerId, accountId).stream()
                .flatMap(group -> rosters.roster(group.getId()).stream())
                .map(GroupRosterQueries.Entry::userId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
