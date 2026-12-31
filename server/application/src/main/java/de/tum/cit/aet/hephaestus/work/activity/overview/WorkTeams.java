package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemRowRepository.Admitted;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The teams and groups that a question names, as far as its reader may see them, with all that is inside them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkTeams {
    /** GitLab's list gives a connected group its bare number, and a subgroup this and the number of another table. */
    private static final String SUBGROUP = "subgroup-";

    private final ActivityPeopleService teams;
    private final ActivityPeopleQueryRepository queries;
    private final WorkItemPeople people;
    private final WorkTypes types;

    /**
     * @param teams GitHub teams: work of a member in a repository of the team
     * @param groups GitLab's subgroups: all work in their projects
     * @param organizations GitLab's connected groups, each with its tool: all work in their projects
     * @param members the stored accounts of the members of {@code teams}; null if the work need not be of a member
     * @param keys the members as the reader sees them
     */
    record Chosen(
            Set<Long> teams,
            Set<Long> groups,
            Set<String> organizations,
            @Nullable Set<Long> members,
            Set<String> keys) {
        Chosen onlyGroups() {
            return new Chosen(Set.of(), groups, organizations, null, keys);
        }

        Chosen onlyRepositoriesOfTeams() {
            return new Chosen(teams, Set.of(), Set.of(), null, keys);
        }
    }

    /** A hidden or secret team is not in the list that this asks, so it answers like a number that no team has. */
    Chosen chosen(Admitted reader, WorkItemQuery query) {
        var visible = teams.filters(reader.workspaceId()).teams();
        var ofTeams = within(visible, "team", "", query);
        var users = ofTeams.isEmpty()
                ? Set.<Long>of()
                : ActivityTeamAccess.members(queries, reader.workspaceId(), ofTeams)
                        .actorIds();
        // A member whom the reader cannot see is not told as somebody of the team either.
        var keys = people.keysOf(reader, people.of(reader, users));
        return new Chosen(
                ofTeams,
                within(visible, "group", SUBGROUP, query),
                types.organizations(query),
                Set.copyOf(keys.keySet()),
                Set.copyOf(keys.values()));
    }

    /**
     * @param word the tool's own word for its teams, which is also the filter that names them
     * @param prefix what the tool's list puts before the number of a team
     */
    private static Set<Long> within(List<ActivityTeamDTO> visible, String word, String prefix, WorkItemQuery query) {
        var asked = query.all(word);
        var pending = visible.stream()
                .filter(team -> team.reference() instanceof ProviderReference.Visible shown
                        && shown.noun().one().equals(word)
                        && asked.contains(prefix + team.id()))
                .map(ActivityTeamDTO::id)
                .collect(Collectors.toCollection(ArrayDeque::new));
        var found = new HashSet<Long>();
        while (!pending.isEmpty()) {
            long next = pending.pop();
            if (found.add(next))
                pending.addAll(visible.stream()
                        .filter(team -> team.parentId() != null && team.parentId() == next)
                        .map(ActivityTeamDTO::id)
                        .toList());
        }
        return found;
    }
}
