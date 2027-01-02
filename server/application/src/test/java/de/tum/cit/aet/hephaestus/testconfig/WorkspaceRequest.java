package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * This thread as the filters leave it for a request: a person who just signed in, in the workspace that they opened
 * with a role. The role is the one of that moment. The membership in the database is the caller's to make.
 */
public final class WorkspaceRequest {

    private WorkspaceRequest() {}

    /** Runs the work as that request, and leaves the thread with no person and no workspace. */
    public static void run(long accountId, Workspace workspace, WorkspaceRole role, Runnable work) {
        open(accountId, workspace, role);
        try {
            OrganizationJobs.workspace(workspace.getId()).run(work);
        } finally {
            close();
        }
    }

    /** For a test that is one request. It calls {@link #close} when it ends. */
    public static void open(long accountId, Workspace workspace, WorkspaceRole role) {
        var token = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(accountId))
                .build();
        var signIn = FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.AUTHORIZATION_CODE_AUTHORITY);
        var person = SecurityContextHolder.createEmptyContext();
        person.setAuthentication(new JwtAuthenticationToken(token, List.of(signIn)));
        SecurityContextHolder.setContext(person);
        WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(workspace, Set.of(role), null));
    }

    public static void close() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
    }
}
