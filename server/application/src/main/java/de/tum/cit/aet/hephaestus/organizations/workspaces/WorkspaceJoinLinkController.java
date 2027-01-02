package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceJoinLinks.WorkspaceJoinLinkDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@RequireAtLeastWorkspaceAdmin
@RequestMapping("/members/join-link")
@RequiredArgsConstructor
public class WorkspaceJoinLinkController {
    private final WorkspaceJoinLinks links;

    @GetMapping
    public ResponseEntity<WorkspaceJoinLinkDTO> getWorkspaceJoinLink(WorkspaceContext workspace) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(links.read(workspace.id()));
    }

    @PostMapping
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_TOKEN")
    @RequiresRecentSignIn(refusal = "WORKSPACE_TOKEN_REPLACEMENT")
    public ResponseEntity<WorkspaceJoinLinkDTO> replaceWorkspaceJoinLink(WorkspaceContext workspace) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(links.replace(workspace.id()));
    }

    @DeleteMapping
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_TOKEN")
    @RecentSignInExempt(reason = "Revocation ends access through the link.")
    public ResponseEntity<Void> revokeWorkspaceJoinLink(WorkspaceContext workspace) {
        links.revoke(workspace.id());
        return ResponseEntity.noContent().build();
    }
}
