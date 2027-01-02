package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogTagRequestDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.LearningCatalogEntryDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.LearningCatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.SaveLearningCatalogEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.SetCatalogOfferedRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ValidLearningKey;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The catalog of the instance: what every workspace can take. */
@RestController
@RequestMapping("/admin/learning-catalog")
@RequireInstanceAdmin
@RecentSignInExempt(reason = "The catalog holds texts to learn from, and no access or credential depends on it")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class LearningCatalogController {
    private static final String CHANGED = "Somebody changed the catalog after the admin opened it";

    private final LearningCatalog catalog;
    private final LearningCatalogService changes;

    @GetMapping("/entries")
    @Operation(
            operationId = "listLearningCatalog",
            summary = "List the catalog: the competencies in their order, then the material by its name")
    public List<LearningCatalogItemDTO> list() {
        return catalog.entries().stream().map(LearningCatalogItemDTO::of).toList();
    }

    @GetMapping("/entries/{key}")
    @Operation(operationId = "getLearningCatalogEntry", summary = "Read an entry of the catalog")
    public LearningCatalogEntryDTO get(@PathVariable String key) {
        return LearningCatalogEntryDTO.of(
                catalog.entry(key).orElseThrow(() -> new EntityNotFoundException("Catalog entry", key)));
    }

    @PutMapping("/entries/{key}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_CATALOG_ENTRY")
    @Operation(
            operationId = "saveLearningCatalogEntry",
            summary = "Add an entry or change it",
            description = "A workspace that has the entry keeps its copy until its admin takes the new text.")
    @ApiResponse(responseCode = "200", description = "The saved entry")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED + ", or the key of a new entry is in use",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningCatalogEntryDTO save(
            @PathVariable @ValidLearningKey String key,
            @RequestBody @Valid SaveLearningCatalogEntryRequestDTO request) {
        return LearningCatalogEntryDTO.of(changes.save(key, request.kind(), request.tag(), request.content()));
    }

    @DeleteMapping("/entries/{key}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_CATALOG_ENTRY")
    @Operation(
            operationId = "resetLearningCatalogEntry",
            summary = "Go back to the released text, or delete an entry that was added here")
    @ApiResponse(responseCode = "204", description = "The catalog has no own text with this key")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> reset(@PathVariable String key, @RequestParam String tag) {
        changes.reset(key, tag);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/entries/{key}/own-text")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_CATALOG_ENTRY")
    @Operation(
            operationId = "keepLearningCatalogText",
            summary = "Keep the text of this instance although the release brings a newer one")
    @ApiResponse(responseCode = "200", description = "The entry, without a waiting release")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningCatalogEntryDTO keepOwn(@PathVariable String key, @RequestBody @Valid CatalogTagRequestDTO request) {
        return LearningCatalogEntryDTO.of(changes.keepOwn(key, request.tag()));
    }

    @PatchMapping("/entries/{key}/offered")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_CATALOG_ENTRY")
    @Operation(
            operationId = "setLearningCatalogOffered",
            summary = "Say whether workspaces can take an entry",
            description = "Workspaces that have it keep it.")
    @ApiResponse(responseCode = "200", description = "The entry")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningCatalogEntryDTO offered(
            @PathVariable String key, @RequestBody @Valid SetCatalogOfferedRequestDTO request) {
        return LearningCatalogEntryDTO.of(changes.setOffered(key, request.tag(), request.offered()));
    }

    @PutMapping("/order")
    @AuditExempt(reason = "Order changes presentation only")
    @Operation(operationId = "setLearningCatalogOrder", summary = "Put the competencies of the catalog in a new order")
    @ApiResponse(responseCode = "204", description = "The competencies have this order")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> order(@RequestBody @Valid ChangeKeysRequestDTO request) {
        changes.setOrder(request.from(), request.to());
        return ResponseEntity.noContent().build();
    }
}
