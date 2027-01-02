package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeReleaseService;
import de.tum.cit.aet.hephaestus.learning.practice.dto.CreatePracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeGroupDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.ReorderRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SetFeedbackModeRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.UpdatePracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-groups")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
public class PracticeGroupController {
    private final PracticeGroupService groups;
    private final PracticeReleaseService releases;
    private final CatalogOriginPresenter presenter;
    private final PublicApiUrls publicApiUrls;

    @GetMapping
    @Operation(operationId = "listPracticeGroups")
    public List<PracticeGroupDTO> list(
            WorkspaceContext ctx, @RequestParam(required = false) @Nullable Boolean shownToPeopleOnly) {
        return presenter.presentGroups(ctx.id(), groups.listGroups(ctx, shownToPeopleOnly));
    }

    @GetMapping("/{groupSlug}")
    @Operation(operationId = "getPracticeGroup")
    public ResponseEntity<PracticeGroupDTO> get(WorkspaceContext ctx, @PathVariable String groupSlug) {
        return ResponseEntity.ok()
                .eTag(releases.groupResetTag(ctx, groupSlug))
                .body(presenter.present(ctx.id(), groups.getGroup(ctx, groupSlug)));
    }

    @PostMapping
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_GROUP")
    @Operation(operationId = "createPracticeGroup")
    @ApiResponse(responseCode = "201", description = "Practice group created")
    public ResponseEntity<PracticeGroupDTO> create(
            WorkspaceContext ctx, @RequestBody @Valid CreatePracticeGroupRequestDTO input) {
        var group = groups.createGroup(
                ctx,
                input.slug(),
                new GroupAttributes(input.name(), input.description(), input.position(), input.icon(), input.color()),
                input.shownToPeople());
        return ResponseEntity.created(publicApiUrls.uri(
                        "/workspaces/{workspaceSlug}/practice-groups/{slug}", ctx.slug(), group.getSlug()))
                .body(presenter.present(ctx.id(), group));
    }

    @PatchMapping("/{groupSlug}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_GROUP")
    @Operation(operationId = "updatePracticeGroup")
    public PracticeGroupDTO update(
            WorkspaceContext ctx,
            @PathVariable String groupSlug,
            @RequestBody @Valid UpdatePracticeGroupRequestDTO input) {
        return presenter.present(
                ctx.id(),
                groups.updateGroup(
                        ctx,
                        groupSlug,
                        new GroupAttributes(input.name(), input.description(), null, input.icon(), input.color()),
                        input.shownToPeople()));
    }

    @PatchMapping("/{groupSlug}/feedback-mode")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_GROUP")
    @Operation(operationId = "setGroupFeedbackMode")
    public PracticeGroupDTO mode(
            WorkspaceContext ctx, @PathVariable String groupSlug, @RequestBody @Valid SetFeedbackModeRequestDTO input) {
        return presenter.present(
                ctx.id(), groups.setFeedbackMode(ctx, groupSlug, input.feedbackMode(), input.workCopyEnabled()));
    }

    @PutMapping("/order")
    @AuditExempt(reason = "Order changes presentation only")
    @Operation(operationId = "reorderPracticeGroups")
    public List<PracticeGroupDTO> reorder(WorkspaceContext ctx, @RequestBody @Valid ReorderRequestDTO input) {
        groups.reorder(ctx, input.slugs());
        return presenter.presentGroups(ctx.id(), groups.listGroups(ctx, null));
    }

    @RecentSignInExempt(reason = "a workspace admin can create the group again")
    @DeleteMapping("/{groupSlug}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_GROUP")
    @Operation(operationId = "deletePracticeGroup")
    @ApiResponse(responseCode = "204", description = "Practice group deleted")
    public ResponseEntity<Void> delete(
            WorkspaceContext ctx,
            @PathVariable String groupSlug,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        groups.deleteGroup(ctx, groupSlug, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @RecentSignInExempt(
            reason = "returns the group to the catalog version, which a workspace admin can customize again")
    @DeleteMapping("/{groupSlug}/catalog-customization")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_GROUP")
    @Operation(operationId = "resetGroupToCatalog")
    public PracticeGroupDTO reset(
            WorkspaceContext ctx,
            @PathVariable String groupSlug,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        return presenter.present(
                ctx.id(),
                releases.resetGroup(ctx, groupSlug, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch)));
    }
}
