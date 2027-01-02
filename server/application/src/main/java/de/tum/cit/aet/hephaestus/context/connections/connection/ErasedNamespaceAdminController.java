package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The instance admin's remedy for a person erasure that completed before Hephaestus erased a personal workspace's
 * namespace at its purge (#6172): the admin guide lists the candidates, and the admin confirms one workspace with the
 * GitHub or GitLab connections that carry the person's login.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/person-data/erased-namespaces")
@RequireInstanceAdmin
@Tag(name = "Person Data", description = "Instance-administrator access and erasure requests")
@RequiredArgsConstructor
public class ErasedNamespaceAdminController {
    private final ErasedNamespaces namespaces;

    public record ErasedNamespaceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long workspaceId,
            @NonNull @NotNull @Size(max = 100) List<@NonNull @NotNull Long> connectionIds) {}

    public record ErasedNamespaceResultDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int erasedConnections) {}

    @PostMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_NAMESPACE_REMEDIED")
    @Operation(
            operationId = "adminEraseNamespace",
            summary = "Erase a purged personal workspace's provider login that an earlier erasure left")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ErasedNamespaceResultDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "The list of connections is missing or not valid",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "403",
            description = "The account is not an instance admin, or must sign in again",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The workspace is not a purged personal workspace with this namespace left, or a connection"
                    + " is not one of its source-control connections",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The provider login is erased and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ErasedNamespaceResultDTO> erase(@Valid @RequestBody ErasedNamespaceDTO request) {
        return ResponseEntity.ok(new ErasedNamespaceResultDTO(
                namespaces.eraseConfirmed(CurrentAccount.requireId(), request.workspaceId(), request.connectionIds())));
    }
}
