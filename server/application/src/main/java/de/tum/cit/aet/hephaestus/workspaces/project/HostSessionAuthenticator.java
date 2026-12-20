package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.core.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.exception.RefusalProblem;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionPrincipal.HostTeamScope;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks a host's session at each request (ADR 0175 rule 5). A token that is not a live editor-host token, or whose
 * account is not active, is {@link Outcome.Invalid} (401). On a route that names a team, an account that is no longer a
 * current member of the team and its workspace, or a workspace that is not active, is {@link Outcome.NotMember}, which
 * answers like an unknown team (404).
 * Leaving a team therefore cuts access to that team at once and leaves the session and the other teams alone.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "host-sessions", propagate = false)
public class HostSessionAuthenticator {

    private final HostSessions sessions;
    private final AccountDirectory accounts;
    private final ProjectTeams teams;
    private final ProjectTeamMemberRepository members;
    private final WorkspaceSummaryQuery workspaces;

    @NamedInterface(name = "host-sessions", propagate = false)
    public sealed interface Outcome {
        @NamedInterface(name = "host-sessions", propagate = false)
        record Granted(HostSessionPrincipal principal, List<HostScope> scopes) implements Outcome {}

        @NamedInterface(name = "host-sessions", propagate = false)
        record Invalid() implements Outcome {}

        @NamedInterface(name = "host-sessions", propagate = false)
        record NotMember() implements Outcome {}
    }

    /** A team as a request path names it: under the slug of its workspace. */
    @NamedInterface(name = "host-sessions", propagate = false)
    public record TeamPath(String workspaceSlug, UUID teamId) {}

    /** @param team the team that the request path names, or null for a route that names none */
    @Transactional(readOnly = true)
    public Outcome authenticate(String token, @Nullable TeamPath team) {
        var session = sessions.verify(token).orElse(null);
        if (session == null
                || accounts.find(session.accountId())
                        .filter(AccountDirectory.AccountView::active)
                        .isEmpty()) {
            return new Outcome.Invalid();
        }
        if (team == null) {
            return new Outcome.Granted(
                    new HostSessionPrincipal(session.sessionId(), session.accountId(), session.kind(), null),
                    session.scopes());
        }
        UUID teamId = team.teamId();
        // Only the current slug names the workspace: an old slug answers like an unknown team, so no redirect tells
        // where the workspace went.
        var workspaceId = members.findStandingWorkspaceOf(session.accountId(), teamId)
                .filter(workspace -> teams.isCurrentMember(workspace, teamId, session.accountId()))
                .filter(workspace -> workspaces
                        .findState(workspace)
                        .filter(state -> state.active() && state.slug().equals(team.workspaceSlug()))
                        .isPresent())
                .orElse(null);
        if (workspaceId == null) {
            return new Outcome.NotMember();
        }
        return new Outcome.Granted(
                new HostSessionPrincipal(
                        session.sessionId(),
                        session.accountId(),
                        session.kind(),
                        new HostTeamScope(workspaceId, teamId)),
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

    /** A host request that carries the account session cookie (rule 7): refused before any credential is read. */
    public static ProblemDetail sessionRefused() {
        return ProblemType.SESSION_REFUSED.problem(
                HttpStatus.BAD_REQUEST,
                "Session refused",
                "An editor host sends its host session token only, without a Hephaestus session.");
    }
}
