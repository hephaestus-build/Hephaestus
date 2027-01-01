package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.HostSessions;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.errors.RefusalProblem;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Checks a host's session at each request (ADR 0175 rule 5). A token that is not a live editor-host token, or whose
 * account is not active, is {@link Outcome.Invalid} (401). On a route that names a workspace, an account that
 * is no longer a current member of it, or a workspace that is not active, is {@link Outcome.NotMember}, which answers
 * like an unknown one (404). Leaving a workspace therefore cuts access to it at once and leaves the session and
 * the other workspaces alone.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class HostSessionAuthenticator {

    private final HostSessions sessions;
    private final People accounts;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceMemberships workspaceMembers;

    public sealed interface Outcome {
        record Granted(HostSessionPrincipal principal, List<HostScope> scopes) implements Outcome {}

        record Invalid() implements Outcome {}

        record NotMember() implements Outcome {}
    }

    /** @param workspaceSlug the workspace that the request path names, or null for a route that names none */
    @Transactional(readOnly = true)
    public Outcome authenticate(String token, @Nullable String workspaceSlug) {
        var session = sessions.verify(token).orElse(null);
        if (session == null
                || accounts.find(session.accountId())
                        .filter(People.AccountView::active)
                        .isEmpty()) {
            return new Outcome.Invalid();
        }
        if (workspaceSlug == null) return granted(session, null);
        // Only the current slug names the workspace: an old slug answers like an unknown one, so no redirect tells
        // where the workspace went.
        var workspaceId = workspaces
                .findActiveIdBySlug(workspaceSlug)
                .filter(workspace -> workspaceMembers
                        .activeRole(workspace, session.accountId())
                        .isPresent())
                .filter(workspace -> workspaces
                        .findState(workspace)
                        .filter(state -> state.active() && state.slug().equals(workspaceSlug))
                        .isPresent())
                .orElse(null);
        if (workspaceId == null) {
            return new Outcome.NotMember();
        }
        return granted(session, workspaceId);
    }

    private static Outcome.Granted granted(HostSessions.Verified session, @Nullable Long workspaceId) {
        return new Outcome.Granted(
                new HostSessionPrincipal(session.sessionId(), session.accountId(), session.kind(), workspaceId),
                session.scopes());
    }

    /** Every 401 of the host API, one body, so it does not tell a missing, unknown, ended or inactive session apart. */
    public static ProblemDetail invalidGrant() {
        return ProblemType.GRANT_INVALID.problem(
                HttpStatus.UNAUTHORIZED, "Sign-in not valid", "This editor's sign-in is no longer valid.");
    }

    /** A session whose account is no longer a member answers like a workspace that does not exist (rule 5). */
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
