package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.people.WorkspaceDirectoryDTO.DirectoryWorkDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.workspace.team.TeamService;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.MembershipViews;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspaceDirectoryService {
    private final MembershipViews memberships;
    private final WorkspaceQueries workspaces;
    private final WorkspaceAccessService authorization;
    private final TeamService teams;
    private final RepositoryReadAccess access;
    private final DirectoryWorkRepository work;
    private final ScmReferences references;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkspaceDirectoryDTO read(long workspaceId, long reader) {
        var accounts = memberships.directory(workspaceId);
        var roots = teams.getRoots(workspaceId);
        var nodes = teams.getAllTeams(workspaceId);
        Long roster = authorization.isAdmin()
                ? workspaces
                        .organizationId(workspaceId)
                        .flatMap(id -> roots.stream()
                                .filter(root -> id.equals(root.id()))
                                .map(root -> root.connectionId())
                                .findFirst())
                        .orElse(null)
                : null;
        var readable = access.confirmedByConnection(workspaceId, reader);
        var repositories = readable.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        if (repositories.isEmpty() || accounts.isEmpty()) {
            return new WorkspaceDirectoryDTO(accounts, roots, nodes, List.of(), roster);
        }

        record Actor(String accountId, String source, String id) {}
        var actors = accounts.stream()
                .flatMap(account -> account.identities().stream()
                        .filter(ProviderReference.Visible.class::isInstance)
                        .map(ProviderReference.Visible.class::cast)
                        .map(identity ->
                                new Actor(account.id(), identity.origin().sourceKey(), identity.id())))
                .collect(Collectors.toSet());
        var sources = references.page(workspaceId);
        var items = new ArrayList<DirectoryWorkDTO>();
        for (var row : work.openItems(workspaceId, repositories)) {
            if (!readable.getOrDefault(row.connectionId(), Set.of()).contains(row.repositoryId())) continue;
            var page = sources.onConnection(row.connectionId());
            var item = page.work(
                    row.providerId(),
                    row.itemId(),
                    row.pullRequest() ? ScmItemEvents.PULL_REQUEST : ScmItemEvents.ISSUE,
                    row.number(),
                    row.title(),
                    row.url(),
                    row.draft(),
                    page.repository(row.providerId(), row.repositoryId(), row.path()));
            var accountId = Long.toString(row.accountId());
            if (item instanceof ProviderReference.Visible visible
                    && actors.contains(
                            new Actor(accountId, visible.origin().sourceKey(), Long.toString(row.actorId())))) {
                var state = row.draft()
                        ? new ProviderReference.State("DRAFT", "Draft", null)
                        : new ProviderReference.State("OPEN", "Open", null);
                items.add(new DirectoryWorkDTO(
                        accountId,
                        visible.withState(state),
                        row.decision() == null ? null : ReviewDecision.valueOf(row.decision()),
                        row.checks() == null ? null : CheckState.valueOf(row.checks())));
            }
        }
        return new WorkspaceDirectoryDTO(accounts, roots, nodes, items, roster);
    }
}
