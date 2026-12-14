package de.tum.cit.aet.hephaestus.activity.overview;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.WorkspaceTeamScopeResolver;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.text.Collator;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves workspace membership for open work. */
@Service
@RequiredArgsConstructor
class ActivityScopeResolver {

    static final Collator NAMES = Collator.getInstance(Locale.ROOT);
    static final Comparator<UserInfoDTO> BY_NAME =
            Comparator.comparing(UserInfoDTO::name, NAMES).thenComparing(UserInfoDTO::login, NAMES);

    private final WorkspaceActorSelector actorSelector;
    private final WorkspaceQueries workspaces;
    private final WorkspaceTeamScopeResolver teamScopes;
    private final ActivityScmFacts scm;

    /** A member of the workspace by login, including one hidden from workspace activity. */
    @Transactional(readOnly = true)
    public long memberId(long workspaceId, String login) {
        return actorSelector
                .connectedProviderId(workspaceId)
                .flatMap(providerId -> scm.memberId(workspaceId, login, providerId))
                .orElseThrow(() -> new EntityNotFoundException("Member", login));
    }

    /**
     * The ids of the workspace's teams the member is in, hidden or not: hiding a team shapes workspace activity, not what
     * the member is asked to do. On GitHub a sub-team's members are its parent's members too: {@code Team.members}
     * defaults to {@code membership: ALL}, and the team sync stores what it lists.
     *
     * @see <a href="https://docs.github.com/en/graphql/reference/objects#team">GitHub Team.members</a>
     */
    @Transactional(readOnly = true)
    public Set<Long> memberTeamIds(long workspaceId, long memberId) {
        var workspace = workspaces.organizationScope(workspaceId).orElseThrow();
        return teamScopes
                .resolve(workspace)
                .map(scope -> scm.memberTeamIds(memberId, scope.accountLogin(), scope.providerId()))
                .orElse(Set.of());
    }
}
