package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The records that an instance admin delivered for the signed-in person's access request. Only that person
 * lists and downloads them: a request that delivers nothing to the caller answers 404, never 403.
 */
@ConditionalOnServerRole
@RestController
@RequestMapping("/user/person-data-deliveries")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class PersonDataDeliveryController {
    private final PersonDataDelivery delivery;

    public record PersonDataDeliveryDTO(
            @NonNull UUID id,
            @NonNull Instant deliveredAt,
            @NonNull Instant expiresAt) {}

    @GetMapping
    @Operation(
            operationId = "listPersonDataDeliveries",
            summary = "List the records that an instance admin delivered for your access request")
    public ResponseEntity<List<PersonDataDeliveryDTO>> list() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(delivery.deliveries(PersonAct.fromPrincipal()).stream()
                        .map(d -> new PersonDataDeliveryDTO(d.id(), d.deliveredAt(), d.expiresAt()))
                        .toList());
    }

    @RateLimited(RateLimit.EXPORT)
    @GetMapping("/{id}/download")
    @Operation(operationId = "downloadPersonDataDelivery", summary = "Download the delivered records as they are now")
    @ApiResponse(
            responseCode = "200",
            description = "The delivered records as a JSON file",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> download(@PathVariable UUID id) {
        byte[] payload = delivery.render(id, PersonAct.fromPrincipal())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "These records are no longer available. Ask your privacy contact to deliver them again."));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("hephaestus-records-" + id + ".json")
                                .build()
                                .toString())
                .body(payload);
    }
}
