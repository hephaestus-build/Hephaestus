package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

/** The page of an entry, for every member. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class LearningController {
    private final LearningPages pages;

    @GetMapping("/entries/{key}")
    @RateLimited(RateLimit.WORK_READ)
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "getLearningEntry",
            summary = "Read an outcome, an activity or a resource",
            description =
                    "An archived entry opens too. An entry that was never published is not found. The place of a resource in the work of the team is there only if you can open it.")
    public LearningEntryDTO entry(WorkspaceContext ctx, @PathVariable String key) {
        return pages.entry(ctx, key);
    }
}
