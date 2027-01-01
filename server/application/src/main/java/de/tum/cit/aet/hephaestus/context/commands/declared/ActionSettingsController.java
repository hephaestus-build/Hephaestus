package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.accounts.signin.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** Which actions in the connected tools a workspace allows. The integrations declare the actions. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/action-settings")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
@Tag(name = "Action settings", description = "What Hephaestus may do in the tools of a workspace")
public class ActionSettingsController {
    private final ActionSettings settings;

    /** One action. A name without {@code byDefault} comes from an earlier release, and can only be reset. */
    public record ActionSettingDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Stable name of the tool")
            String tool,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Stable name of the action",
                    example = "REPLY")
            String action,

            @Schema(description = "Name of the tool for people. Absent when this release does not declare the action")
            @Nullable
            String toolName,

            @Schema(description = "How the tool names the action. Absent when this release does not declare it")
            @Nullable
            String nativeName,

            @Schema(description = "What the action does. Absent when this release does not declare it") @Nullable
            String description,

            @Schema(description = "What the workspace chose. Absent when the default holds") @Nullable
            Boolean chosen,

            @Schema(description = "What holds without a choice. Absent when this release does not declare the action")
            @Nullable
            Boolean byDefault,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether Hephaestus may take the action now")
            boolean enabled) {
        static ActionSettingDTO of(ActionSettings.Setting setting) {
            return new ActionSettingDTO(
                    setting.tool(),
                    setting.action(),
                    setting.toolName(),
                    setting.nativeName(),
                    setting.words(),
                    setting.chosen(),
                    setting.byDefault(),
                    setting.enabled());
        }
    }

    public record ChooseActionDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull
            Boolean enabled) {}

    @GetMapping
    @Operation(operationId = "listActionSettings", summary = "List the actions that the workspace can switch on or off")
    @ApiResponse(responseCode = "200", description = "Each action, by tool and name")
    public List<ActionSettingDTO> list(WorkspaceContext workspace) {
        return settings.list(workspace.id()).stream().map(ActionSettingDTO::of).toList();
    }

    @PutMapping("/{tool}/{action}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    @Operation(operationId = "chooseActionSetting", summary = "Switch an action on or off")
    @ApiResponse(responseCode = "200", description = "Each action after the change")
    @ApiResponse(
            responseCode = "404",
            description = "This release declares no such action",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<ActionSettingDTO> choose(
            WorkspaceContext workspace,
            @PathVariable String tool,
            @PathVariable String action,
            @Valid @RequestBody ChooseActionDTO body) {
        settings.choose(workspace.id(), tool, action, body.enabled());
        return list(workspace);
    }

    @RecentSignInExempt(reason = "a workspace admin can choose again, and the default comes from the release")
    @DeleteMapping("/{tool}/{action}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "WORKSPACE_FEATURES")
    @Operation(operationId = "resetActionSetting", summary = "Remove the choice, so that the default holds again")
    @ApiResponse(responseCode = "200", description = "Each action after the change. Without a choice nothing changes")
    public List<ActionSettingDTO> reset(
            WorkspaceContext workspace, @PathVariable String tool, @PathVariable String action) {
        settings.reset(workspace.id(), tool, action);
        return list(workspace);
    }
}
