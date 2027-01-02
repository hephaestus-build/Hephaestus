package de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/connections/{connectionId}/figma/access")
@RequiredArgsConstructor
@ApiResponse(
        responseCode = "400",
        description = "The account link, authorization or file confirmation is invalid",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "403",
        description = "The member or connection no longer has access",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "404",
        description = "The workspace does not exist, or the account cannot open it",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class FigmaAccessController {
    private final FigmaMemberAccess access;

    public record FigmaAuthorizationDTO(@NonNull URI url) {
        @Override
        public String toString() {
            return "FigmaAuthorizationDTO";
        }
    }

    public record FigmaReturnDTO(
            @NotBlank @Size(max = 4096) String code,
            @NotBlank @Size(max = 64) String state) {
        @Override
        public String toString() {
            return "FigmaReturnDTO";
        }
    }

    public record ConfirmFigmaFileDTO(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,128}")
            String fileKey) {}

    @PostMapping
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(responseCode = "200", description = "The authorization URL", useReturnTypeSchema = true)
    @Operation(operationId = "startFigmaAccess", summary = "Request permission to check your access to Figma files")
    public FigmaAuthorizationDTO start(WorkspaceContext workspace, @PathVariable long connectionId) {
        return new FigmaAuthorizationDTO(
                access.start(new Receiver(workspace.id(), connectionId), CurrentAccount.requireId()));
    }

    @PostMapping("/return")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(responseCode = "204", description = "The linked account granted access", content = @Content)
    @Operation(operationId = "finishFigmaAccess", summary = "Verify the Figma account that approved the request")
    public void finish(
            WorkspaceContext workspace, @PathVariable long connectionId, @Valid @RequestBody FigmaReturnDTO result) {
        access.finish(
                new Receiver(workspace.id(), connectionId), CurrentAccount.requireId(), result.state(), result.code());
    }

    @PostMapping("/files")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(responseCode = "204", description = "Figma confirmed access to the file", content = @Content)
    @Operation(operationId = "confirmFigmaFile", summary = "Check your access to a selected file in Figma")
    public void confirm(
            WorkspaceContext workspace, @PathVariable long connectionId, @Valid @RequestBody ConfirmFigmaFileDTO file) {
        if (!access.confirm(
                new Receiver(workspace.id(), connectionId), CurrentAccount.requireId(), file.fileKey(), true))
            throw new InvalidInputException("We could not confirm your access to this file in this workspace.");
    }

    @DeleteMapping
    @RecentSignInExempt(reason = "A member can withdraw only their own access and can authorize Figma again.")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "204", description = "The member removed access", content = @Content)
    @Operation(
            operationId = "revokeFigmaAccess",
            summary = "Remove your file confirmations and the Figma permission from this workspace")
    public void revoke(WorkspaceContext workspace, @PathVariable long connectionId) {
        access.revoke(new Receiver(workspace.id(), connectionId), CurrentAccount.requireId());
    }
}
