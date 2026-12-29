package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceJoinLinks.WorkspaceJoinPreviewDTO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Nonmembers prove access with the token and slug together, outside the member-only workspace filter. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/workspace-joins/{workspaceSlug}")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class WorkspaceJoinController {
    private final WorkspaceJoinLinks links;

    public record WorkspaceJoinRequestDTO(@Nullable String token) {
        @Override
        public String toString() {
            return "WorkspaceJoinRequestDTO[redacted]";
        }
    }

    @PostMapping("/preview")
    @RateLimited(RateLimit.OPEN_REQUEST)
    public WorkspaceJoinPreviewDTO previewWorkspaceJoin(
            @PathVariable String workspaceSlug, @Valid @RequestBody WorkspaceJoinRequestDTO request) {
        return links.open(workspaceSlug, CurrentAccount.requireId(), request.token(), false);
    }

    @PostMapping
    @RateLimited(RateLimit.OPEN_REQUEST)
    public WorkspaceJoinPreviewDTO joinWorkspace(
            @PathVariable String workspaceSlug, @Valid @RequestBody WorkspaceJoinRequestDTO request) {
        return links.open(workspaceSlug, CurrentAccount.requireId(), request.token(), true);
    }
}
