package de.tum.cit.aet.hephaestus.accounts.clients.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.AppRegistrationsDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.IntegrationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.RegisterAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.UpdateAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.IntegrationAppService;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.IntegrationAppService.Administration;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/integration-apps")
@RequireOrganizationAdmin
@Tag(name = "Integration apps")
@ApiResponse(
        responseCode = "403",
        description = "The account is not an admin of this organization, or needs a recent sign-in",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@RequiredArgsConstructor
public class OrganizationAppController {
    private final IntegrationAppService apps;

    @GetMapping
    @Operation(operationId = "listOrganizationApps", summary = "List apps registered for this organization")
    @ApiResponse(responseCode = "200", description = "The providers and the registered apps")
    public ResponseEntity<AppRegistrationsDTO> list() {
        return ResponseEntity.ok(apps.list(Administration.ORGANIZATION));
    }

    @PostMapping
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(operationId = "registerOrganizationApp", summary = "Register an app for this organization")
    @ApiResponse(responseCode = "201", description = "The app is registered")
    @ApiResponse(
            responseCode = "400",
            description = "The app cannot have these values. The answer says what to change.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "An enabled app for this server exists",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<IntegrationAppDTO> create(@Valid @RequestBody RegisterAppDTO body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(apps.create(Administration.ORGANIZATION, body));
    }

    @PatchMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(
            operationId = "updateOrganizationApp",
            summary = "Change credentials, disable or enable an app for this organization")
    @ApiResponse(responseCode = "200", description = "The app is changed")
    @ApiResponse(
            responseCode = "400",
            description = "The app cannot have these values. The answer says what to change.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No such app",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The app changed, or another app for this server is enabled",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<IntegrationAppDTO> update(@PathVariable UUID id, @Valid @RequestBody UpdateAppDTO body) {
        return ResponseEntity.ok(apps.update(Administration.ORGANIZATION, id, body));
    }

    @DeleteMapping("/{id}")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "INTEGRATION_APP_CHANGED")
    @Operation(
            operationId = "removeOrganizationApp",
            summary = "Remove an app from this organization",
            description = "Refused while a connection or a sign-in method uses the app.")
    @ApiResponse(responseCode = "204", description = "The app is removed")
    @ApiResponse(
            responseCode = "404",
            description = "No such app",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "A connection or a sign-in method uses the app",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> remove(@PathVariable UUID id) {
        apps.remove(Administration.ORGANIZATION, id);
        return ResponseEntity.noContent().build();
    }
}
