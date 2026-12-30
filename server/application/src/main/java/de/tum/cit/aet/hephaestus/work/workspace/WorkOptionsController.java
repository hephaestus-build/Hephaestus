package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/work-options")
@RequiredArgsConstructor
@Tag(name = "Work Options", description = "Kinds of work available to this member")
public class WorkOptionsController {
    private final MemberWorkSources sources;
    private final WorkOptions options;

    @GetMapping
    @Operation(summary = "List work kinds, their terms and the events and copies each source supports")
    public WorkOptionsDTO getWorkOptions(WorkspaceContext workspace) {
        long accountId = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new EntityNotFoundException("Account", "current account"));
        return options.options(sources.visible(workspace.id(), accountId));
    }
}
