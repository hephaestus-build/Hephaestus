package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * The provider rows that a workspace may name by id. Workspaces share these rows, so an id from a request proves
 * nothing: resolve it here before any other use (ADR 0084 rule 6). An id outside the workspace is empty, as an unknown
 * one is.
 */
@Service
public class WorkspaceMirror {

    private final TeamRepository teams;
    private final RepositoryRepository repositories;
    private final LabelRepository labels;
    private final WorkspaceQueries workspaces;
    private final WorkspaceTeamScopeResolver teamScopes;

    public WorkspaceMirror(
            TeamRepository teams,
            RepositoryRepository repositories,
            LabelRepository labels,
            WorkspaceQueries workspaces,
            WorkspaceTeamScopeResolver teamScopes) {
        this.teams = teams;
        this.repositories = repositories;
        this.labels = labels;
        this.workspaces = workspaces;
        this.teamScopes = teamScopes;
    }

    /** The team, if it belongs to the organization that the workspace is connected to. */
    public Optional<Team> team(long workspaceId, long teamId) {
        return workspaces
                .organizationScope(workspaceId)
                .flatMap(teamScopes::resolve)
                .flatMap(scope -> teams.findById(teamId).filter(scope::contains));
    }

    /** The repository, if the workspace monitors it. */
    public Optional<Repository> repository(long workspaceId, long repositoryId) {
        return repositories.isMonitored(workspaceId, repositoryId)
                ? repositories.findById(repositoryId)
                : Optional.empty();
    }

    /** The label, if the workspace monitors its repository. */
    public Optional<Label> label(long workspaceId, long labelId) {
        return labels.findById(labelId)
                .filter(label -> repositories.isMonitored(
                        workspaceId, label.getRepository().getId()));
    }
}
