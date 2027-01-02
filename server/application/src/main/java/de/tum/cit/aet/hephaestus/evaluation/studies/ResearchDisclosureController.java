package de.tum.cit.aet.hephaestus.evaluation.studies;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosure.Closure;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureSubject.RemovalReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction.Days;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Instance-wide research disclosure; every operation checks the operator's deployment assurance policy. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/research-disclosures")
@RequireInstanceAdmin
@RecentSignInExempt(reason = "Every entry enforces deployment assurance through AdminPasskeyAccess.requireFresh")
@Tag(name = "Research", description = "Instance-admin research disclosures and downstream removal receipts")
public class ResearchDisclosureController {

    private final ResearchDisclosureService service;
    private final AdminPasskeyAccess passkeys;
    private final Workspaces workspaces;

    public ResearchDisclosureController(
            ResearchDisclosureService service, AdminPasskeyAccess passkeys, Workspaces workspaces) {
        this.service = service;
        this.passkeys = passkeys;
        this.workspaces = workspaces;
    }

    public record ReleaseResearchDatasetDTO(
            @NonNull @NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}")
            String workspaceId,

            @NonNull @NotNull LocalDate firstDay,
            @NonNull @NotNull LocalDate lastDay,
            @NonNull @NotNull Instant useUntil) {}

    public record RecordResearchRemovalsDTO(
            @NonNull @NotEmpty List<@NotBlank String> participantKeys) {}

    public record CloseResearchDisclosureDTO(
            @NonNull @NotNull Closure closure) {}

    public record ResearchRemovalObligationDTO(
            @NonNull String participantKey,
            @NonNull RemovalReason reason,
            @NonNull Instant requiredAt) {}

    public record ResearchRemovalDisclosureDTO(
            @NonNull String datasetId,
            @NonNull String workspaceId,
            @NonNull Instant createdAt,
            @NonNull Instant useUntil,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean useExpired,

            @NonNull List<ResearchRemovalObligationDTO> removals) {}

    public record ResearchRemovalReceiptDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int recorded) {}

    /** UTC days, the last one included. */
    public record ResearchDaysDTO(
            @Nullable @Schema(description = "Absent when every day through the last day is meant")
            LocalDate firstDay,

            @NonNull @NotNull LocalDate lastDay) {
        static ResearchDaysDTO of(Days days) {
            return new ResearchDaysDTO(days.firstDay(), days.lastDay());
        }

        Days toDays() {
            return new Days(firstDay, lastDay);
        }
    }

    public record ResearchReservedDaysDTO(
            @NonNull String workspaceId,

            @Nullable
            @Schema(
                    description = "The export that includes these days. They stay reserved. Absent for days that are"
                            + " reserved without an export record, which an instance admin can change.")
            String datasetId,

            @NonNull ResearchDaysDTO days) {}

    public record ReserveResearchDaysDTO(
            @NonNull @NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}")
            String workspaceId,

            @NonNull @NotNull @Valid ResearchDaysDTO days) {}

    public record NarrowResearchReservedDaysDTO(
            @NonNull @NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}")
            String workspaceId,

            @NonNull @NotNull @Valid ResearchDaysDTO reserved,

            @NonNull
            @NotNull
            @Size(max = 100)
            @Schema(
                    description = "The parts that stay reserved, one for each export without a record. Empty to make"
                            + " every one of these days available.")
            List<@NotNull @Valid ResearchDaysDTO> keep) {}

    @RateLimited(RateLimit.FILE_EXPORT)
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            operationId = "releaseResearchDataset",
            summary = "Release and download one consented research dataset",
            description = "Records a disclosure and returns its JSON file once. The file is pseudonymous personal"
                    + " data. It is not stored for redownload. The configured research question and fixed dataset"
                    + " purpose apply; the request cannot override them.")
    @ApiResponse(
            responseCode = "200",
            description = "Research dataset JSON attachment",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "409",
            description =
                    "research-window-overlap: an earlier export of this workspace includes at least one requested UTC day,"
                            + " or the day is reserved."
                            + " Or consent changed or a restore lost a release record. Nothing was exported.",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "422",
            description = "research-too-few-participants: the dataset would have fewer participants than"
                    + " hephaestus.research.min-people. Or the window holds too many records. Nothing was recorded.",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESEARCH_DATASET_RELEASED")
    public ResponseEntity<byte[]> release(@Valid @RequestBody ReleaseResearchDatasetDTO request) {
        long admin = requireActor();
        long workspaceId = requireTeamWorkspaceId(request.workspaceId());
        var released = service.release(workspaceId, request.firstDay(), request.lastDay(), request.useUntil(), admin);
        String disposition = ContentDisposition.attachment()
                .filename("hephaestus-research-" + released.datasetId() + ".json")
                .build()
                .toString();
        // The service's authorization/audit transaction has committed before HTTP writes these bytes.
        return noStore(HttpStatus.OK)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .body(released.content());
    }

    @PostMapping("/removal-checks")
    @Operation(
            operationId = "checkResearchRemovals",
            summary = "Check and record research removal obligations",
            description = "Records newly detected obligations and returns every open disclosure, including those"
                    + " with no removals owed. Closed disclosures are excluded.")
    @AuditExempt(reason = "Records consent-derived obligations; creates no dataset or external-removal attestation")
    public ResponseEntity<List<ResearchRemovalDisclosureDTO>> checkRemovals() {
        requireActor();
        var manifest = service.removalManifest().stream()
                .map(disclosure -> new ResearchRemovalDisclosureDTO(
                        disclosure.datasetId().toString(),
                        Long.toString(disclosure.workspaceId()),
                        disclosure.createdAt(),
                        disclosure.useUntil(),
                        disclosure.useExpired(),
                        disclosure.removals().stream()
                                .map(obligation -> new ResearchRemovalObligationDTO(
                                        obligation.participantKey(), obligation.reason(), obligation.requiredAt()))
                                .toList()))
                .toList();
        return noStore(HttpStatus.OK).body(manifest);
    }

    @PostMapping("/{datasetId}/removal-receipts")
    @Operation(
            operationId = "recordResearchRemovals",
            summary = "Attest removal of participant keys from retained research copies",
            description = "Records the operator's statement. Hephaestus cannot inspect or revoke downloaded copies.")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESEARCH_REMOVAL_RECORDED")
    public ResponseEntity<ResearchRemovalReceiptDTO> recordRemoved(
            @PathVariable UUID datasetId, @Valid @RequestBody RecordResearchRemovalsDTO request) {
        long admin = requireActor();
        int recorded = service.recordRemoved(datasetId, request.participantKeys(), admin);
        return noStore(HttpStatus.OK).body(new ResearchRemovalReceiptDTO(recorded));
    }

    @PostMapping("/{datasetId}/closure")
    @Operation(
            operationId = "closeResearchDisclosure",
            summary = "Attest destruction or anonymization of every retained research copy",
            description = "Closes the disclosure and deletes its protected subject mapping. This is an operator"
                    + " attestation, not a check of the research team's storage.")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESEARCH_REMOVAL_RECORDED")
    public ResponseEntity<Void> close(
            @PathVariable UUID datasetId, @Valid @RequestBody CloseResearchDisclosureDTO request) {
        long admin = requireActor();
        service.close(datasetId, request.closure(), admin);
        return noStore(HttpStatus.NO_CONTENT).build();
    }

    @GetMapping("/reserved-days")
    @Operation(
            operationId = "listResearchReservedDays",
            summary = "List the days that no new research export may include",
            description = "Covers every workspace. Days with a dataset ID come from an export. The other days were"
                    + " reserved by a restore or by an instance admin.")
    public ResponseEntity<List<ResearchReservedDaysDTO>> listReservedDays() {
        requireActor();
        var reserved = service.reservedDays().stream()
                .map(row -> new ResearchReservedDaysDTO(
                        Long.toString(row.workspaceId()),
                        row.datasetId() == null ? null : row.datasetId().toString(),
                        ResearchDaysDTO.of(row.days())))
                .toList();
        return noStore(HttpStatus.OK).body(reserved);
    }

    @PostMapping("/reserved-days")
    @Operation(
            operationId = "reserveResearchDays",
            summary = "Reserve days of an export that has no record here",
            description = "A new export of the workspace cannot include these days.")
    @ApiResponse(responseCode = "204", description = "Reserved")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESEARCH_RESERVED_DAYS_CHANGED")
    public ResponseEntity<Void> reserveDays(@Valid @RequestBody ReserveResearchDaysDTO request) {
        long admin = requireActor();
        long workspaceId = requireTeamWorkspaceId(request.workspaceId());
        service.reserveDays(workspaceId, request.days().toDays(), admin);
        return noStore(HttpStatus.NO_CONTENT).build();
    }

    @PostMapping("/reserved-days/narrowing")
    @Operation(
            operationId = "narrowResearchReservedDays",
            summary = "Make days available that are reserved without an export record",
            description = "Records the operator's statement that no export without a record here includes the days that"
                    + " become available. The days of a recorded export stay reserved.")
    @ApiResponse(responseCode = "204", description = "Changed")
    @ApiResponse(
            responseCode = "409",
            description = "The named days are no longer reserved. Nothing changed.",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESEARCH_RESERVED_DAYS_CHANGED")
    public ResponseEntity<Void> narrowReservedDays(@Valid @RequestBody NarrowResearchReservedDaysDTO request) {
        long admin = requireActor();
        service.narrowReservedDays(
                parseWorkspaceId(request.workspaceId()),
                request.reserved().toDays(),
                request.keep().stream().map(ResearchDaysDTO::toDays).toList(),
                admin);
        return noStore(HttpStatus.NO_CONTENT).build();
    }

    private long requireActor() {
        passkeys.requireFresh();
        return CurrentAccount.requireId();
    }

    private long requireTeamWorkspaceId(String value) {
        long id = parseWorkspaceId(value);
        if (workspaces.find(id).filter(workspace -> !workspace.personal()).isEmpty()) {
            throw new EntityNotFoundException("Workspace", id);
        }
        return id;
    }

    private static long parseWorkspaceId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The workspace ID is not valid.", invalid);
        }
    }

    private static ResponseEntity.BodyBuilder noStore(HttpStatus status) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.PRAGMA, "no-cache");
    }
}
