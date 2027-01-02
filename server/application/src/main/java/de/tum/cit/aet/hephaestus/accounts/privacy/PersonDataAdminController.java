package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest.State;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/person-data")
@RequireOrganizationAdmin
@Tag(name = "Person Data", description = "Instance-administrator erasure requests")
@RequiredArgsConstructor
public class PersonDataAdminController {
    private final PersonDataService service;
    private final PersonIdentityResolver resolver;
    private final PersonDataAnswers answers;
    private final PersonDataCopies copies;
    private final ObjectMapper mapper;
    private final AuthEventLogger audit;

    public record PersonDataProviderDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long id,
            @NonNull String type,
            @NonNull String serverUrl) {}

    @GetMapping("/providers")
    @Operation(
            operationId = "adminListPersonDataProviders",
            summary = "List exact provider instances without credentials")
    public ResponseEntity<List<PersonDataProviderDTO>> providers() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(resolver.providers().stream()
                        .map(p -> new PersonDataProviderDTO(
                                p.id(), p.type(), p.server().value()))
                        .toList());
    }

    public record IdentityDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) @Positive
            long serverId,

            @NonNull @Size(min = 1, max = 255) String subject,
            @Nullable @Size(min = 1, max = 255) String providerTeamId) {
        PersonIdentity identity() {
            return new PersonIdentity(serverId, subject, providerTeamId);
        }
    }

    public record PreviewRequestDTO(
            @Nullable @Positive Long accountId,

            @NonNull @NotNull @Size(max = PersonIdentityResolver.MAX_SUPPLIED_IDENTITIES)
            List<@Valid IdentityDTO> identities) {}

    public record ErasureRequestDTO(
            @NonNull @NotNull Boolean externalCopiesRemoved,

            @Nullable @Schema(description = "One listed copy or more may still exist. Never with externalCopiesRemoved")
            Boolean externalCopiesUnconfirmed) {}

    /**
     * A copy outside Hephaestus that may hold the person's words. {@code handler} says who acts on it: the administrator,
     * Hephaestus deleting its own Slack reply, or the administrator after Hephaestus could not delete the reply.
     */
    public record ExternalDeliveryDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long workspaceId,
            @NonNull String locator,
            PersonDataService.@NonNull CopyHandler handler,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "The copy appeared after an admin confirmed the erasure")
            boolean addedAfterConfirmation) {}

    /** One identity of the person. The login lets the administrator check that the ID belongs to the right person. */
    public record ResolvedIdentityDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long serverId,
            @NonNull String subject,
            @Nullable String providerTeamId,

            @Nullable @Schema(description = "The login at the provider. Absent if Hephaestus knows none")
            String login) {}

    /** Why a person cannot export their own data. */
    public enum NoOwnExport {
        NEVER_SIGNED_IN,
        BLOCKED
    }

    public record PersonDataScopeDTO(
            @Nullable Long accountId,

            @Nullable
            @Schema(description = "The name of the account. Absent without an account, and after its deletion")
            String accountName,

            @Nullable
            @Schema(
                    description =
                            "Why the person cannot export their own data. An admin downloads the copy of a person who never signed in")
            NoOwnExport noOwnExport,

            @NonNull List<ResolvedIdentityDTO> identities) {}

    /**
     * How far an erasure is with a store. {@code DONE} says that its step ran, not that no record is left: some stores
     * keep one by design. {@code NOT_CONFIRMED}: the erasure stopped before it confirmed the store. Resume finishes it.
     */
    public enum PersonDataStoreState {
        NOT_DONE,
        DONE,
        NOT_CONFIRMED
    }

    /** One store that the erasure covers. */
    public record PersonDataStoreDTO(
            @NonNull String name,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "How many records of the person the request found in this store")
            long records,

            @NonNull PersonDataStoreState state) {}

    public record PersonDataRequestDTO(
            @NonNull UUID id,
            @NonNull State state,
            @NonNull Instant expiresAt,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description =
                            "Whether the request found any data beside requests about the person. An identity with a typing error finds none.")
            boolean dataFound,

            @NonNull List<PersonDataStoreDTO> stores,
            @NonNull List<ExternalDeliveryDTO> externalDeliveries,
            @Nullable String failureCode,
            PersonDataRequest.@Nullable WaitingFor waitingFor,
            @Nullable PersonDataScopeDTO scope) {}

    @PostMapping("/preview")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_PREVIEWED")
    @Operation(
            operationId = "adminPreviewPersonData",
            summary = "Resolve exact identities and preview every personal-data store")
    public ResponseEntity<PersonDataRequestDTO> preview(@Valid @RequestBody PreviewRequestDTO body) {
        var snapshot = service.preview(
                CurrentAccount.requireId(),
                body.accountId(),
                body.identities().stream().map(IdentityDTO::identity).toList());
        record(
                AuthEvent.EventType.PERSON_DATA_PREVIEWED,
                requestDetails(snapshot.request().getId()));
        return response(snapshot);
    }

    @GetMapping("/{id}")
    @Operation(operationId = "adminGetPersonDataRequest", summary = "Get a person-data preview or erasure receipt")
    public ResponseEntity<PersonDataRequestDTO> get(@PathVariable UUID id) {
        return response(service.get(id));
    }

    @PostMapping("/{id}/copy")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_EXPORTED")
    @Operation(operationId = "adminDownloadPersonData", summary = "Download the copy for a person who never signed in")
    @ApiResponse(
            responseCode = "200",
            description = "The data of the person as a JSON file",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "409",
            description = "The person has an account, or the preview is no longer open",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<byte[]> copy(@PathVariable UUID id) {
        var copy = copies.of(id);
        // The audit trail has the download before the admin has the file.
        record(
                AuthEvent.EventType.PERSON_DATA_EXPORTED,
                mapper.writeValueAsString(new CopyDetails(id, copy.identities())));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("hephaestus-export-" + id + ".json")
                                .build()
                                .toString())
                .body(copy.file());
    }

    /** The erasure of the person clears these details, because they name the person. */
    record CopyDetails(UUID request, List<PersonIdentity> identities) {}

    @PostMapping("/{id}/erase")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @Operation(operationId = "adminErasePersonData", summary = "Start or resume the preview's audited erasure job")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = PersonDataRequestDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The linked accounts changed, the preview expired, or a listed copy has no answer",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "The erasure is on hold and its journal copy is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<PersonDataRequestDTO> erase(
            @PathVariable UUID id, @Valid @RequestBody ErasureRequestDTO body) {
        service.requestErasure(
                id,
                CurrentAccount.requireId(),
                body.externalCopiesRemoved(),
                Boolean.TRUE.equals(body.externalCopiesUnconfirmed()));
        record(AuthEvent.EventType.PERSON_DATA_ERASURE_REQUESTED, requestDetails(id));
        return response(service.get(id));
    }

    /** The details of an event that names the request, never the person: the request's own record holds its scope. */
    private static String requestDetails(UUID id) {
        return "{\"request\":\"" + id + "\"}";
    }

    private void record(AuthEvent.EventType type, String details) {
        if (!audit.event(type, AuthEvent.Result.SUCCESS)
                .actingAccount(CurrentAccount.requireId())
                .details(details)
                .record())
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
    }

    private ResponseEntity<PersonDataRequestDTO> response(PersonDataService.Snapshot snapshot) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(answers.of(snapshot));
    }
}
