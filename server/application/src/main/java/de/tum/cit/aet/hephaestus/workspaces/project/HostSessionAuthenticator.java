package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.errors.RefusalProblem;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionPrincipal.HostTeamScope;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks a host's session at each request (ADR 0175 rule 5). A token that is not a live editor-host token, or whose
 * account is not active, is {@link Outcome.Invalid} (401). On a route that names a team or a workspace, an account that is
 * no longer a current member of it, or a workspace that is not active, is {@link Outcome.NotMember}, which answers like
 * an unknown one (404).
 * Leaving a team therefore cuts access to that team at once and leaves the session and the other teams alone.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class HostSessionAuthenticator {

    private final HostSessions sessions;
    private final AccountDirectory accounts;
    private final ProjectTeams teams;
    private final ProjectTeamMemberRepository members;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceMemberships workspaceMembers;

    public sealed interface Outcome {
        record Granted(HostSessionPrincipal principal, List<HostScope> scopes) implements Outcome {}

        record Invalid() implements Outcome {}

        record NotMember() implements Outcome {}
    }

    /**
     * What a request path names: a workspace by its slug, and one of its teams.
     *
     * @param teamId null on a route of the workspace that names no team
     */
    public record HostPath(String workspaceSlug, @Nullable UUID teamId) {}

    /** @param path what the request path names, or null for a route that names no workspace */
    @Transactional(readOnly = true)
    public Outcome authenticate(String token, @Nullable HostPath path) {
        var session = sessions.verify(token).orElse(null);
        if (session == null
                || accounts.find(session.accountId())
                        .filter(AccountDirectory.AccountView::active)
                        .isEmpty()) {
            return new Outcome.Invalid();
        }
        if (path == null) return granted(session, null, null);
        UUID teamId = path.teamId();
        // Only the current slug names the workspace: an old slug answers like an unknown one, so no redirect tells
        // where the workspace went.
        var workspaceId = (teamId == null
                        ? workspaces
                                .findActiveIdBySlug(path.workspaceSlug())
                                .filter(workspace -> workspaceMembers
                                        .activeRole(workspace, session.accountId())
                                        .isPresent())
                        : members.findStandingWorkspaceOf(session.accountId(), teamId)
                                .filter(workspace -> teams.isCurrentMember(workspace, teamId, session.accountId())))
                .filter(workspace -> workspaces
                        .findState(workspace)
                        .filter(state -> state.active() && state.slug().equals(path.workspaceSlug()))
                        .isPresent())
                .orElse(null);
        if (workspaceId == null) {
            return new Outcome.NotMember();
        }
        return granted(session, workspaceId, teamId == null ? null : new HostTeamScope(workspaceId, teamId));
    }

    private static Outcome.Granted granted(
            HostSessions.Verified session, @Nullable Long workspaceId, @Nullable HostTeamScope team) {
        return new Outcome.Granted(
                new HostSessionPrincipal(session.sessionId(), session.accountId(), session.kind(), workspaceId, team),
                session.scopes());
    }

    /** Every 401 of the host API, one body, so it does not tell a missing, unknown, ended or inactive session apart. */
    public static ProblemDetail invalidGrant() {
        return ProblemType.GRANT_INVALID.problem(
                HttpStatus.UNAUTHORIZED, "Sign-in not valid", "This editor's sign-in is no longer valid.");
    }

    /** A session whose account is no longer a member answers like a team that does not exist (rule 5). */
    public static ProblemDetail unknownTeam() {
        return RefusalProblem.UNKNOWN_TEAM.create();
    }

    /** The same for a route that names a workspace and no team. */
    public static ProblemDetail unknownWorkspace() {
        return RefusalProblem.UNKNOWN_WORKSPACE.create();
    }

    /** A host request that carries the account session cookie (rule 7): refused before any credential is read. */
    public static ProblemDetail sessionRefused() {
        return ProblemType.SESSION_REFUSED.problem(
                HttpStatus.BAD_REQUEST,
                "Session refused",
                "An editor host sends its host session token only, without a Hephaestus session.");
    }
}
