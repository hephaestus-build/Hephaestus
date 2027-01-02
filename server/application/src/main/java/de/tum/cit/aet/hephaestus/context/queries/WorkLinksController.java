package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@ConditionalOnServerRole
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Validated
public class WorkLinksController {
    private final ItemReaders readers;

    @Schema(name = "WorkLinkTarget")
    public record WorkLinkTargetDTO(
            @NonNull String itemId,
            @NonNull String kind,
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable String version) {}

    /** A link can occur in untrusted text. Only a provider's authorized reader may interpret it. */
    @GetMapping("/work/links/resolve")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(
            responseCode = "200",
            description = "The accessible item or the part of it that the link names",
            useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = "The link is invalid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "The link does not identify one accessible item",
            content = @Content)
    @Operation(operationId = "resolveWorkLink", summary = "Find the item and place that the reader can open in Work")
    public ResponseEntity<WorkLinkTargetDTO> resolve(
            WorkspaceContext workspace, @RequestParam @Size(max = 2048) String url) {
        URI link;
        try {
            link = URI.create(url);
        } catch (IllegalArgumentException _) {
            throw new InvalidInputException("Choose a link to work.");
        }
        if (!"https".equalsIgnoreCase(link.getScheme()) || link.getHost() == null || link.getRawUserInfo() != null)
            throw new InvalidInputException("Choose an HTTPS link to work.");
        long account = CurrentAccount.requireId();
        Optional<WorkLinkTargetDTO> result = Optional.empty();
        for (long connection : readers.active(workspace.id()).keySet()) {
            try {
                var reader = readers.bind(workspace.id(), connection, account, Purpose.VIEW);
                var target = reader.resolve(link);
                if (target.isEmpty()) continue;
                var address = target.orElseThrow();
                if (reader.visibility(address).isEmpty()) continue;
                var location = new WorkLinkTargetDTO(
                        address.item(),
                        address.kind(),
                        address.partType().map(PartType::wire).orElse(null),
                        address.partKey().orElse(null),
                        address.version().orElse(null));
                if (result.isPresent() && !result.orElseThrow().equals(location)) {
                    return ResponseEntity.notFound()
                            .cacheControl(CacheControl.noStore())
                            .build();
                }
                result = Optional.of(location);
            } catch (SecurityException refused) {
                // A connection can be disconnected or lose access during resolution.
            }
        }
        return result.map(target ->
                        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(target))
                .orElseGet(() -> ResponseEntity.notFound()
                        .cacheControl(CacheControl.noStore())
                        .build());
    }
}
