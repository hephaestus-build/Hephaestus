package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.ai.models.CompleteLlmModelPriceRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.CreateLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelService;
import de.tum.cit.aet.hephaestus.ai.models.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmModelPriceRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmModelSharingRequestDTO;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Instance-admin management of the LLM catalog model list: CRUD plus pricing and sharing.
 *
 * <p>Deliberately no class-level {@code @WorkspaceAgnostic} — a controller-wide tenancy bypass would
 * excuse every statement any handler ever reaches; the cross-tenant repository queries carry it.
 */
@RestController
@RequestMapping("/admin/llm")
@Tag(name = "Admin LLM", description = "Instance-admin LLM connection and settings management")
@RecentSignInExempt(reason = "curates the model catalog and its prices; the credentials live on the connection")
@RequireInstanceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
public class LlmModelAdminController {

    private final LlmModelService modelService;
    private final PublicApiUrls publicApiUrls;
    private final LlmModelToolChoiceTests toolChoiceTests;

    @RateLimited(RateLimit.MODEL_CHECK)
    @PostMapping("/connections/{connectionId}/models")
    @Operation(summary = "Create a model on an LLM connection", operationId = "adminCreateLlmModel")
    @ApiResponse(responseCode = "201", description = "Model created; URL in the Location header")
    @ApiResponse(
            responseCode = "404",
            description = "LLM connection not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "A model with this slug or upstream model id already exists on the connection",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_CREATED")
    public ResponseEntity<LlmModelDTO> create(
            @PathVariable Long connectionId, @Valid @RequestBody CreateLlmModelRequestDTO request) {
        LlmModel created = modelService.create(connectionId, request);
        // The create has committed, so a test that does not finish leaves the model saved and untested.
        ToolChoiceTestError testError = toolChoiceTests.testInstanceAfterSave(created.getId());
        URI location = publicApiUrls.uri("/admin/llm/models/{id}", created.getId());
        return ResponseEntity.created(location).body(toDTO(modelService.get(created.getId()), testError));
    }

    @GetMapping("/models")
    @Operation(summary = "List LLM catalog models", operationId = "adminListLlmModels")
    public ResponseEntity<List<LlmModelDTO>> list() {
        List<LlmModel> models = modelService.list();
        List<Long> modelIds = models.stream().map(LlmModel::getId).toList();
        var currentPrices = modelService.currentPricesByModelId(modelIds);
        var grantedWorkspaceIds = modelService.grantedWorkspaceIdsByModelId(modelIds);
        return ResponseEntity.ok(models.stream()
                .map(model -> LlmModelDTO.from(
                        model,
                        currentPrices.get(model.getId()),
                        grantedWorkspaceIds.getOrDefault(model.getId(), List.of()),
                        null))
                .toList());
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PatchMapping("/models/{id}")
    @Operation(summary = "Update a model's metadata", operationId = "adminUpdateLlmModel")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = LlmModelDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "LLM model not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "Another model on the connection already uses this upstream model id",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_UPDATED")
    public ResponseEntity<LlmModelDTO> update(
            @PathVariable Long id, @Valid @RequestBody UpdateLlmModelRequestDTO request) {
        boolean enabling =
                Boolean.TRUE.equals(request.enabled()) && !modelService.get(id).isEnabled();
        LlmModel saved = modelService.update(id, request);
        if (!enabling || saved.getForcedToolChoice() != null) return ResponseEntity.ok(toDTO(saved, null));
        // An untested model that goes live is tested once, after its save has committed.
        ToolChoiceTestError testError = toolChoiceTests.testInstanceAfterSave(id);
        return ResponseEntity.ok(toDTO(modelService.get(id), testError));
    }

    @RateLimited(RateLimit.MODEL_CHECK)
    @PutMapping("/models/{id}/capabilities")
    @Operation(
            summary = "Probe the model's forced tool-choice capability",
            operationId = "adminProbeLlmModelCapabilities")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_UPDATED")
    public ResponseEntity<LlmModelCapabilitiesDTO> probeCapabilities(@PathVariable Long id) {
        return ResponseEntity.ok(toolChoiceTests.testInstance(id));
    }

    @DeleteMapping("/models/{id}")
    @Operation(summary = "Delete an LLM catalog model", operationId = "adminDeleteLlmModel")
    @ApiResponse(responseCode = "204", description = "Model deleted")
    @ApiResponse(
            responseCode = "404",
            description = "LLM model not found",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "Cannot delete a model still assigned to a purpose",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_DELETED")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        modelService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/models/{id}/price")
    @Operation(summary = "Reprice a model", operationId = "adminUpdateLlmModelPrice")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = LlmModelDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "LLM model not found",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_PRICE_CHANGED")
    public ResponseEntity<LlmModelDTO> updatePrice(
            @PathVariable Long id, @Valid @RequestBody UpdateLlmModelPriceRequestDTO request) {
        modelService.updatePrice(id, request);
        return ResponseEntity.ok(toDTO(modelService.get(id), null));
    }

    @GetMapping("/models/{id}/prices/incomplete")
    @Operation(
            summary = "List prices with missing cache rates, newest first",
            operationId = "adminListIncompleteLlmModelPrices")
    public OffsetPageDTO<LlmModelPriceDTO> incompletePrices(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return OffsetPageDTO.from(modelService.incompletePrices(id, PageRequest.of(page, size)));
    }

    @PutMapping("/models/{id}/prices/{priceId}/cache-rates")
    @Operation(
            summary = "Fill missing cache rates on a current or past price",
            operationId = "adminCompleteLlmModelPrice")
    @ApiResponse(
            responseCode = "200",
            description = "Updated price",
            content = @Content(schema = @Schema(implementation = LlmModelPriceDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "Supply at least one valid rate",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "404",
            description = "Price not found for this model",
            content = @Content(schema = @Schema(hidden = true)))
    @ApiResponse(
            responseCode = "409",
            description = "The price cannot accept these rates",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_PRICE_CHANGED")
    public LlmModelPriceDTO completePrice(
            @PathVariable Long id,
            @PathVariable Long priceId,
            @Valid @RequestBody CompleteLlmModelPriceRequestDTO request) {
        return LlmModelPriceDTO.from(modelService.completePrice(id, priceId, request));
    }

    @PutMapping("/models/{id}/sharing")
    @Operation(summary = "Share a model with all or selected workspaces", operationId = "adminUpdateLlmModelSharing")
    @ApiResponse(
            responseCode = "200",
            description = "OK",
            content = @Content(schema = @Schema(implementation = LlmModelDTO.class)))
    @ApiResponse(
            responseCode = "404",
            description = "LLM model not found",
            content = @Content(schema = @Schema(hidden = true)))
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "LLM_MODEL_SHARING_CHANGED")
    public ResponseEntity<LlmModelDTO> updateSharing(
            @PathVariable Long id, @Valid @RequestBody UpdateLlmModelSharingRequestDTO request) {
        return ResponseEntity.ok(toDTO(modelService.updateSharing(id, request), null));
    }

    private LlmModelDTO toDTO(LlmModel model, @Nullable ToolChoiceTestError toolChoiceTestError) {
        return LlmModelDTO.from(
                model,
                modelService.currentPrice(model.getId()),
                modelService.grantedWorkspaceIds(model.getId()),
                toolChoiceTestError);
    }
}
