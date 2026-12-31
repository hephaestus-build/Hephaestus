package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemRowRepository.Admitted;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ToolPlaces;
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
    private final ScmPlaces places;
    private final WorkItemPeople people;

    /**
     * @param teams the repositories of the chosen GitHub teams: work of a member in one of them counts
     * @param groups the projects in the chosen GitLab groups: all work in them counts
     * @param members the stored accounts of the members of the teams; null if the work need not be of a member
     * @param keys the members as the reader sees them
     */
    record Chosen(
            Set<Long> teams, Set<Long> groups, @Nullable Set<Long> members, Set<String> keys) {
        Chosen onlyGroups() {
            return new Chosen(Set.of(), groups, null, keys);
        }

        Chosen onlyRepositoriesOfTeams() {
            return new Chosen(teams, Set.of(), null, keys);
        }
    }

    /** A hidden or secret team is not in the list that this asks, so it answers like a number that no team has. */
    Chosen chosen(Admitted reader, WorkItemQuery query) {
        long workspace = reader.workspaceId();
        var visible = places.selectable(workspace, reader.accountId());
        // A team narrows work to that of its members. The answer tells who they are, so the reader must be allowed to
        // know.
        var withPeople =
                visible.stream().filter(ScmPlaces.Selectable::peopleReadable).toList();
        var ofTeams = places.within(workspace, named(withPeople, "team", query));
        // A member whom the reader cannot see is not told as somebody of the team either.
        var keys = people.keysOf(reader, people.of(reader, ofTeams.users()));
        return new Chosen(
                ofTeams.repositories(),
                places.repositories(workspace, named(visible, "group", query)),
                Set.copyOf(keys.keySet()),
                Set.copyOf(keys.values()));
    }

    private static Set<String> named(List<ScmPlaces.Selectable> visible, String word, WorkItemQuery query) {
        var groups = visible.stream().map(ScmPlaces.Selectable::group).toList();
        var keys = groups.stream()
                .filter(group -> query.all(word).stream().anyMatch(number -> group.named(word, number)))
                .map(ToolPlaces.Group::key)
                .collect(Collectors.toSet());
        return ToolPlaces.Group.withDescendants(groups, keys);
    }
}
