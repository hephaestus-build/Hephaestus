package de.tum.cit.aet.hephaestus.accounts.privacy.web;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.dto.ExportCreatedDTO;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.dto.ExportStatusDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.util.Objects;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * GDPR Art. 20 self-service data export under {@code /user/exports}. Asynchronous: POST starts a
 * job (202 + Location), the client polls status, then downloads the JSON bundle once READY.
 *
 * <p>Thin HTTP adapter — all logic + ownership checks live in {@link AccountExportService}. The
 * authenticated account is resolved from the JWT {@code sub} via {@link CurrentAccount}; every
 * read is scoped to that account, and a foreign export id yields 404 (never 403) to avoid
 * enumeration.
 */
@ConditionalOnServerRole
@RestController
@RequestMapping("/user/exports")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
public class AccountExportController {

    private final AccountExportService exportService;
    private final PublicApiUrls publicApiUrls;

    public AccountExportController(AccountExportService exportService, PublicApiUrls publicApiUrls) {
        this.exportService = exportService;
        this.publicApiUrls = publicApiUrls;
    }

    @RateLimited(RateLimit.EXPORT)
    @PostMapping
    @Operation(summary = "Request a data export (async)", operationId = "requestDataExport")
    @ApiResponse(responseCode = "202", description = "Export requested; status URL in the Location header")
    public ResponseEntity<ExportCreatedDTO> requestExport() {
        AccountExport export = exportService.requestExport(PersonAct.fromPrincipal());
        URI location = publicApiUrls.uri("/user/exports/{id}", Objects.requireNonNull(export.getId()));
        return ResponseEntity.accepted()
                .location(location)
                .body(new ExportCreatedDTO(
                        Objects.requireNonNull(export.getId()),
                        export.getStatus().name()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get data-export status", operationId = "getDataExportStatus")
    public ResponseEntity<ExportStatusDTO> status(@PathVariable Long id) {
        ExportStatusDTO status = exportService
                .status(id, PersonAct.fromPrincipal())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "The export was not found."));
        return ResponseEntity.ok(status);
    }

    @RateLimitExempt(reason = "reads one stored file of the account, and the export that built it has a budget")
    @GetMapping("/{id}/download")
    @Operation(summary = "Download the data-export bundle", operationId = "downloadDataExport")
    @ApiResponse(
            responseCode = "200",
            description = "The data export as a JSON file",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> download(@PathVariable Long id) {
        byte[] payload = exportService
                .downloadPayload(id, PersonAct.fromPrincipal())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "The export is not available."));
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("hephaestus-export-" + id + ".json")
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(payload);
    }
}
