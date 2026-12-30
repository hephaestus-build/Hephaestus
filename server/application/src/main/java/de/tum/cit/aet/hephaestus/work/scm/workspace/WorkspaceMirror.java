package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The provider rows that a workspace may name by id. Workspaces share these rows, so an id from a request proves
 * nothing: resolve it here before any other use (ADR 0084 rule 6). An id outside the workspace is empty, as an unknown
 * one is.
 */
@Service
@RequiredArgsConstructor
public class WorkspaceMirror {

    private final TeamRepository teams;
    private final WorkspaceRoots.Organizations links;
    private final WorkspaceOrganizationLookup organizations;
    private final ScmReferences references;

    public record ConnectedRoot(Organization organization, ScmReferences.Page page) {
        public boolean contains(Team team) {
            return team.belongsTo(organization.getId())
                    && Objects.equals(organization.getProviderId(), team.getProviderId());
        }
    }

    /** A provider may have several connections. Match each root to its exact workspace and connection. */
    public List<ConnectedRoot> roots(long workspaceId) {
        var page = references.page(workspaceId);
        return page.connectionIds().stream()
                .sorted()
                .flatMap(id -> links
                        .organizationOf(workspaceId, id)
                        .flatMap(organizations::find)
                        .map(org -> new ConnectedRoot(org, page.onConnection(id)))
                        .filter(root -> root.page()
                                .sources()
                                .containsKey(root.organization().getProviderId()))
                        .stream())
                .toList();
    }

    public Optional<Team> team(long workspaceId, long teamId) {
        var roots = roots(workspaceId);
        return teams.findById(teamId).filter(team -> roots.stream().anyMatch(root -> root.contains(team)));
    }
}
