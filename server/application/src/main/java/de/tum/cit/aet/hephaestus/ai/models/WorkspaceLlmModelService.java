package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.persistence.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * CRUD for models on a workspace's own "bring your own" LLM connection, plus the available-models
 * projection a workspace admin picks a Task's model from.
 *
 * <p>Unlike the instance catalog, a workspace model carries its price inline rather than as a temporal
 * history.
 */
@Service
@RequiredArgsConstructor
public class WorkspaceLlmModelService {

    private final WorkspaceLlmModelRepository modelRepository;
    private final WorkspaceLlmConnectionRepository connectionRepository;
    private final LlmModelRepository instanceModelRepository;
    private final LlmModelPriceRepository instancePriceRepository;
    private final WorkspaceModelAssignmentRepository modelAssignmentRepository;
    private final InstanceLlmSettingsService instanceLlmSettingsService;
    private final AuditLog configAudit;
    private final SystemSecrets secrets;

    @Transactional(readOnly = true)
    public List<WorkspaceLlmModel> list(WorkspaceContext workspaceContext) {
        return modelRepository.findByWorkspaceIdWithConnection(workspaceContext.id());
    }

    @Transactional(readOnly = true)
    public WorkspaceLlmModel get(WorkspaceContext workspaceContext, Long id) {
        return load(workspaceContext, id);
    }

    @Transactional(readOnly = true)
    public List<Long> idsOnConnection(WorkspaceContext workspaceContext, Long connectionId) {
        return modelRepository.findIdsByConnectionIdAndWorkspaceId(connectionId, workspaceContext.id());
    }

    private WorkspaceLlmModel load(WorkspaceContext workspaceContext, Long id) {
        return modelRepository
                .findByIdAndWorkspaceIdWithConnection(id, workspaceContext.id())
                .orElseThrow(() -> new EntityNotFoundException("WorkspaceLlmModel", id));
    }

    @Transactional
    public WorkspaceLlmModel create(
            WorkspaceContext workspaceContext, Long connectionId, CreateWorkspaceLlmModelRequestDTO request) {
        requireByoEnabled();
        Long workspaceId = workspaceContext.id();
        WorkspaceLlmConnection connection = connectionRepository
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("WorkspaceLlmConnection", connectionId));
        String slug = modelSlug(workspaceId, request.slug(), request.displayName());
        if (StringUtils.hasText(request.slug())
                && modelRepository.findByWorkspaceIdAndSlug(workspaceId, slug).isPresent()) {
            throw new LlmModelSlugConflictException(connectionId, slug);
        }
        if (modelRepository.existsByConnectionIdAndWorkspaceIdAndUpstreamModelId(
                connectionId, workspaceId, request.upstreamModelId())) {
            throw new LlmModelUpstreamIdConflictException(connectionId, request.upstreamModelId());
        }

        PricingMode pricingMode = request.pricingMode() != null ? request.pricingMode() : PricingMode.UNPRICED;

        WorkspaceLlmModel model = new WorkspaceLlmModel();
        model.setWorkspaceId(connection.getWorkspaceId());
        model.setConnection(connection);
        model.setSlug(slug);
        model.applySettings(request);
        if (request.enabled() != null) {
            model.setEnabled(request.enabled());
        }
        validateAndApplyPrice(
                model,
                pricingMode,
                request.per1mInputUsd(),
                request.per1mOutputUsd(),
                request.per1mCacheReadUsd(),
                request.per1mCacheWriteUsd(),
                request.priceNote());
        if (model.isEnabled()) {
            requireActivatable(model);
        }

        WorkspaceLlmModel saved;
        try {
            saved = modelRepository.saveAndFlush(model);
        } catch (DataIntegrityViolationException e) {
            if (isUpstreamIdConflict(e)) {
                throw new LlmModelUpstreamIdConflictException(connectionId, request.upstreamModelId(), e);
            }
            throw new LlmModelSlugConflictException(connectionId, slug, e);
        }
        configAudit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.WORKSPACE_LLM_MODEL,
                saved.getId(),
                workspaceId,
                WorkspaceLlmModelSnapshot.of(saved)));
        return saved;
    }

    private String modelSlug(Long workspaceId, @Nullable String requested, String displayName) {
        return CatalogSlug.unique(
                requested,
                displayName,
                slug -> modelRepository
                        .findByWorkspaceIdAndSlug(workspaceId, slug)
                        .isPresent());
    }

    @Transactional
    public WorkspaceLlmModel update(
            WorkspaceContext workspaceContext, Long id, UpdateWorkspaceLlmModelRequestDTO request) {
        WorkspaceLlmModel model = modelRepository
                .findByIdAndWorkspaceIdForUpdate(id, workspaceContext.id())
                .orElseThrow(() -> new EntityNotFoundException("WorkspaceLlmModel", id));
        WorkspaceLlmModelSnapshot before = WorkspaceLlmModelSnapshot.of(model);

        model.changeSettings(request.settingsChange());
        if (request.pricingMode() != null) {
            validateAndApplyPrice(
                    model,
                    request.pricingMode(),
                    request.per1mInputUsd(),
                    request.per1mOutputUsd(),
                    request.per1mCacheReadUsd(),
                    request.per1mCacheWriteUsd(),
                    request.priceNote());
        }
        if (model.isEnabled()) {
            requireActivatable(model);
        }

        WorkspaceLlmModel saved = modelRepository.saveAndFlush(model);
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_LLM_MODEL,
                saved.getId(),
                workspaceContext.id(),
                before,
                WorkspaceLlmModelSnapshot.of(saved)));
        return saved;
    }

    /** The result of the admin's own test of the model, with its audit row. */
    @Transactional
    public void recordCapability(
            WorkspaceContext context,
            Long id,
            String upstream,
            LlmProbeTarget target,
            LlmModelCapabilitiesDTO capability) {
        var change = storeCapability(context, id, upstream, target, capability);
        if (change == null) return;
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_LLM_MODEL, id, context.id(), change.before(), change.after()));
    }

    /**
     * The result of a test that the server ran on its own, after a save, a key change or at start. It writes no audit
     * row: no admin made this change, and the save that started it already wrote its own.
     */
    @Transactional
    public void recordServerTestResult(
            WorkspaceContext context,
            Long id,
            String upstream,
            LlmProbeTarget target,
            LlmModelCapabilitiesDTO capability) {
        storeCapability(context, id, upstream, target, capability);
    }

    private record CapabilityChange(WorkspaceLlmModelSnapshot before, WorkspaceLlmModelSnapshot after) {}

    /** Stores a finished result on the unchanged model, and returns the change, or null for no result. */
    private @Nullable CapabilityChange storeCapability(
            WorkspaceContext context,
            Long id,
            String upstream,
            LlmProbeTarget target,
            LlmModelCapabilitiesDTO capability) {
        if (capability.forcedToolChoice() == null) return null;
        var model = modelRepository
                .findByIdAndWorkspaceIdForUpdate(id, context.id())
                .orElseThrow(() -> new EntityNotFoundException("WorkspaceLlmModel", id));
        var connection = model.getConnection();
        var current = new LlmProbeTarget(
                connection.getBaseUrl(),
                connection.getAuthMode(),
                connection.apiKey(secrets),
                connection.getApiProtocol());
        if (!upstream.equals(model.getUpstreamModelId()) || !target.equals(current))
            throw new InvalidInputException("The model connection changed. Test it again.");
        var before = WorkspaceLlmModelSnapshot.of(model);
        model.setForcedToolChoice(capability.forcedToolChoice());
        return new CapabilityChange(before, WorkspaceLlmModelSnapshot.of(model));
    }

    @Transactional
    public void delete(WorkspaceContext workspaceContext, Long id) {
        WorkspaceLlmModel model = load(workspaceContext, id);
        if (modelAssignmentRepository.existsByWorkspaceModelIdAndWorkspaceId(id, workspaceContext.id())) {
            throw LlmModelInUseException.ofWorkspace(id);
        }
        WorkspaceLlmModelSnapshot before = WorkspaceLlmModelSnapshot.of(model);
        modelRepository.delete(model);
        configAudit.record(
                ConfigAuditEntry.deleted(ConfigAuditEntityType.WORKSPACE_LLM_MODEL, id, workspaceContext.id(), before));
    }

    /**
     * Deliberately not gated on {@code allow_workspace_connections}: already-bound BYO models must stay
     * explicable after an admin turns the setting off.
     */
    @Transactional(readOnly = true)
    public List<AvailableLlmModelDTO> availableModels(WorkspaceContext workspaceContext) {
        List<LlmModel> instanceModels = instanceModelRepository.findVisibleEnabledModels(workspaceContext.id());
        List<Long> instanceModelIds =
                instanceModels.stream().map(LlmModel::getId).toList();
        Map<Long, LlmModelPrice> currentPrices = instanceModelIds.isEmpty()
                ? Map.of()
                : instancePriceRepository.findByModelIdInAndEffectiveToIsNull(instanceModelIds).stream()
                        .collect(Collectors.toMap(price -> price.getModel().getId(), price -> price));

        List<WorkspaceLlmModel> workspaceModels =
                modelRepository.findEnabledWithEnabledConnection(workspaceContext.id());

        List<AvailableLlmModelDTO> result = new ArrayList<>(instanceModels.size() + workspaceModels.size());
        instanceModels.forEach(
                model -> result.add(AvailableLlmModelDTO.fromInstance(model, currentPrices.get(model.getId()))));
        workspaceModels.forEach(model -> result.add(AvailableLlmModelDTO.fromWorkspace(model)));
        return result;
    }

    private void requireByoEnabled() {
        if (!instanceLlmSettingsService.get().isAllowWorkspaceConnections()) {
            throw new AccessForbiddenException("This server does not allow you to connect your own AI provider.");
        }
    }

    private static void validateAndApplyPrice(
            WorkspaceLlmModel model,
            PricingMode pricingMode,
            @Nullable BigDecimal per1mInputUsd,
            @Nullable BigDecimal per1mOutputUsd,
            @Nullable BigDecimal per1mCacheReadUsd,
            @Nullable BigDecimal per1mCacheWriteUsd,
            @Nullable String priceNote) {
        LlmPriceValidation.validate(
                pricingMode, per1mInputUsd, per1mOutputUsd, per1mCacheReadUsd, per1mCacheWriteUsd, priceNote);
        model.setPricingMode(pricingMode);
        model.setPer1mInputUsd(per1mInputUsd);
        model.setPer1mOutputUsd(per1mOutputUsd);
        model.setPer1mCacheReadUsd(per1mCacheReadUsd);
        model.setPer1mCacheWriteUsd(per1mCacheWriteUsd);
        model.setPriceNote(blankToNull(priceNote));
    }

    private static void requireActivatable(WorkspaceLlmModel model) {
        LlmModelReadiness.requireActivatable(model.getConnection().isEnabled(), model.getPricingMode());
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value != null && value.isBlank() ? null : value;
    }

    private static boolean isUpstreamIdConflict(DataIntegrityViolationException e) {
        return DataIntegrityViolationConstraints.hasName(e, "ux_ws_llm_model_connection_upstream");
    }
}
