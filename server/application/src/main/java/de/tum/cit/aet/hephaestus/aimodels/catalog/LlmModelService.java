package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.aimodels.config.PersonalModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.platform.errors.ConfigAuditUnavailableException;
import de.tum.cit.aet.hephaestus.platform.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

/**
 * CRUD, pricing, and sharing for instance-owned LLM catalog models.
 */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance LLM model catalog is global (app_admin-owned), not tenant-scoped")
@ConditionalOnServerRole
public class LlmModelService {

    private final LlmModelRepository modelRepository;
    private final LlmConnectionRepository connectionRepository;
    private final LlmModelPriceRepository priceRepository;
    private final LlmModelWorkspaceGrantRepository grantRepository;
    private final WorkspaceSummaryQuery workspaceSummaries;
    private final WorkspaceModelAssignmentRepository modelAssignmentRepository;
    private final PersonalModelAssignmentRepository personalModelAssignments;
    private final AuditLog llmModelAudit;
    private final SystemSecrets secrets;
    private final ApplicationEventPublisher events;

    @Transactional(readOnly = true)
    public List<LlmModel> list() {
        return modelRepository.findAllWithConnection();
    }

    @Transactional(readOnly = true)
    public List<SharedAdminModelDTO> sharedWithWorkspace(long workspaceId) {
        var enabled = list().stream()
                .filter(model -> model.isEnabled() && model.getConnection().isEnabled())
                .toList();
        var grants = grantedWorkspaceIdsByModelId(
                enabled.stream().map(LlmModel::getId).toList());
        return enabled.stream()
                .filter(model -> model.getVisibility() == ModelVisibility.PUBLIC
                        || grants.getOrDefault(model.getId(), List.of()).contains(workspaceId))
                .map(LlmModelService::adminModel)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SharedAdminModelDTO> enabledSharedModels() {
        return list().stream()
                .filter(model -> model.isEnabled() && model.getConnection().isEnabled())
                .map(LlmModelService::adminModel)
                .toList();
    }

    private static SharedAdminModelDTO adminModel(LlmModel model) {
        return new SharedAdminModelDTO(
                model.getId(), model.getDisplayName(), model.getConnection().getKeyRefusedAt());
    }

    public record SharedAdminModelDTO(
            @NonNull Long id,
            @NonNull String name,
            @Nullable Instant refusedAt) {}

    @Transactional(readOnly = true)
    public LlmModel get(Long id) {
        return modelRepository
                .findByIdWithConnection(id)
                .orElseThrow(() -> new EntityNotFoundException("LlmModel", id));
    }

    @Transactional(readOnly = true)
    public List<Long> idsOnConnection(Long connectionId) {
        return modelRepository.findIdsByConnectionId(connectionId);
    }

    @Transactional(readOnly = true)
    public Map<Long, LlmModelPrice> currentPricesByModelId(List<Long> modelIds) {
        if (modelIds.isEmpty()) {
            return Map.of();
        }
        return priceRepository.findByModelIdInAndEffectiveToIsNull(modelIds).stream()
                .collect(Collectors.toMap(price -> price.getModel().getId(), price -> price));
    }

    @Transactional(readOnly = true)
    public Map<Long, List<Long>> grantedWorkspaceIdsByModelId(List<Long> modelIds) {
        if (modelIds.isEmpty()) {
            return Map.of();
        }
        return grantRepository.findByIdModelIdIn(modelIds).stream()
                .collect(Collectors.groupingBy(
                        grant -> grant.getId().getModelId(),
                        Collectors.mapping(grant -> grant.getId().getWorkspaceId(), Collectors.toList())));
    }

    @Transactional(readOnly = true)
    public List<Long> grantedWorkspaceIds(Long modelId) {
        return grantRepository.findByIdModelId(modelId).stream()
                .map(grant -> grant.getId().getWorkspaceId())
                .toList();
    }

    @Transactional(readOnly = true)
    public @Nullable LlmModelPrice currentPrice(Long modelId) {
        return priceRepository.findByModelIdAndEffectiveToIsNull(modelId).orElse(null);
    }

    @Transactional
    public LlmModel create(Long connectionId, CreateLlmModelRequestDTO request) {
        if (Boolean.TRUE.equals(request.enabled())) {
            throw new InvalidInputException("Create the model disabled, set its price, then activate it.");
        }
        LlmConnection connection = connectionRepository
                .findById(connectionId)
                .orElseThrow(() -> new EntityNotFoundException("LlmConnection", connectionId));
        String slug = modelSlug(connectionId, request.slug(), request.displayName());
        if (StringUtils.hasText(request.slug())
                && modelRepository.findByConnectionIdAndSlug(connectionId, slug).isPresent()) {
            throw new LlmModelSlugConflictException(connectionId, slug);
        }
        if (modelRepository.existsByConnectionIdAndUpstreamModelId(connectionId, request.upstreamModelId())) {
            throw new LlmModelUpstreamIdConflictException(connectionId, request.upstreamModelId());
        }

        LlmModel model = new LlmModel();
        model.setConnection(connection);
        model.setSlug(slug);
        model.applySettings(request);

        LlmModel saved;
        try {
            saved = modelRepository.saveAndFlush(model);
        } catch (DataIntegrityViolationException e) {
            if (isUpstreamIdConflict(e)) {
                throw new LlmModelUpstreamIdConflictException(connectionId, request.upstreamModelId(), e);
            }
            throw new LlmModelSlugConflictException(connectionId, slug, e);
        }
        llmModelAudit.adminAction(new AdminAction.ModelCreated(
                saved.getId(), saved.getConnection().getId(), saved.getSlug()));
        return saved;
    }

    private String modelSlug(Long connectionId, @Nullable String requested, String displayName) {
        return CatalogSlug.unique(
                requested,
                displayName,
                slug -> modelRepository
                        .findByConnectionIdAndSlug(connectionId, slug)
                        .isPresent());
    }

    private void requireActivatable(LlmModel model) {
        LlmModelReadiness.requireActivatable(
                model.getConnection().isEnabled(),
                PricingMode.of(priceRepository
                        .findByModelIdAndEffectiveToIsNull(model.getId())
                        .orElse(null)));
    }

    @Transactional
    public LlmModel update(Long id, UpdateLlmModelRequestDTO request) {
        LlmModel model =
                modelRepository.findByIdForUpdate(id).orElseThrow(() -> new EntityNotFoundException("LlmModel", id));

        model.changeSettings(request.settingsChange());
        if (model.isEnabled()) {
            requireActivatable(model);
        }

        LlmModel saved = modelRepository.saveAndFlush(model);
        llmModelAudit.adminAction(new AdminAction.ModelUpdated(
                saved.getId(), saved.getConnection().getId(), saved.getSlug()));
        return saved;
    }

    /** The result of the admin's own test of the model, with its audit row. */
    @Transactional
    public void recordCapability(Long id, String upstream, LlmProbeTarget target, LlmModelCapabilitiesDTO capability) {
        LlmModel model = storeCapability(id, upstream, target, capability);
        if (model != null)
            llmModelAudit.adminAction(new AdminAction.ModelUpdated(
                    model.getId(), model.getConnection().getId(), model.getSlug()));
    }

    /**
     * The result of a test that the server ran on its own, after a save, a key change or at start. It writes no audit
     * row: no admin made this change, and the save that started it already wrote its own.
     */
    @Transactional
    public void recordServerTestResult(
            Long id, String upstream, LlmProbeTarget target, LlmModelCapabilitiesDTO capability) {
        storeCapability(id, upstream, target, capability);
    }

    /** Stores a finished result on the unchanged model, and returns the model, or null for no result. */
    private @Nullable LlmModel storeCapability(
            Long id, String upstream, LlmProbeTarget target, LlmModelCapabilitiesDTO capability) {
        if (capability.forcedToolChoice() == null) return null;
        var model =
                modelRepository.findByIdForUpdate(id).orElseThrow(() -> new EntityNotFoundException("LlmModel", id));
        var connection = model.getConnection();
        var current = new LlmProbeTarget(
                connection.getBaseUrl(),
                connection.getAuthMode(),
                connection.apiKey(secrets),
                connection.getApiProtocol());
        if (!upstream.equals(model.getUpstreamModelId()) || !target.equals(current))
            throw new InvalidInputException("The model connection changed. Test it again.");
        model.setForcedToolChoice(capability.forcedToolChoice());
        return model;
    }

    @Transactional
    public void delete(Long id) {
        // A personal assignment holds this row until it commits, so the check below sees it.
        LlmModel model =
                modelRepository.findByIdForUpdate(id).orElseThrow(() -> new EntityNotFoundException("LlmModel", id));
        if (modelAssignmentRepository.existsByInstanceModelId(id))
            throw LlmModelInUseException.ofWorkspaceAssignment(id);
        if (personalModelAssignments.existsByModelId(id)) throw LlmModelInUseException.ofPersonalSettings(id);
        modelRepository.delete(model);
        llmModelAudit.adminAction(new AdminAction.ModelDeleted(
                model.getId(), model.getConnection().getId(), model.getSlug()));
    }

    /**
     * Repricing is temporal supersede-on-insert: {@code ux_llm_model_price_open} allows at most one open
     * price row per model, so the current one must be closed before the replacement is inserted.
     */
    @Transactional
    public LlmModelPrice updatePrice(Long modelId, UpdateLlmModelPriceRequestDTO request) {
        LlmModel model = modelRepository
                .findByIdForUpdate(modelId)
                .orElseThrow(() -> new EntityNotFoundException("LlmModel", modelId));
        validatePriceRequest(request);
        if (model.isEnabled() && request.pricingMode() == PricingMode.UNPRICED) {
            throw new InvalidInputException("Disable the model before you change its price to UNPRICED.");
        }

        Instant now = Instant.now();
        priceRepository.findByModelIdAndEffectiveToIsNull(modelId).ifPresent(open -> {
            open.setEffectiveTo(now);
            // saveAndFlush, not save: Hibernate orders queued INSERTs ahead of queued UPDATEs, so
            // without an explicit flush the new open row reaches the database while this one is
            // still open and ux_llm_model_price_open rejects the reprice.
            priceRepository.saveAndFlush(open);
        });

        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(request.pricingMode());
        price.setPer1mInputUsd(request.per1mInputUsd());
        price.setPer1mOutputUsd(request.per1mOutputUsd());
        price.setPer1mCacheReadUsd(request.per1mCacheReadUsd());
        price.setPer1mCacheWriteUsd(request.per1mCacheWriteUsd());
        price.setNote(blankToNull(request.note()));
        price.setEffectiveFrom(now);

        LlmModelPrice saved = priceRepository.save(price);
        llmModelAudit.adminAction(new AdminAction.ModelPriceChanged(
                modelId, saved.getPricingMode().name()));
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<LlmModelPriceDTO> incompletePrices(Long modelId, Pageable pageable) {
        return priceRepository.findIncomplete(modelId, pageable);
    }

    public record LlmModelPriceCompletedEvent(long priceId) {}

    @Transactional
    public LlmModelPrice completePrice(Long modelId, Long priceId, CompleteLlmModelPriceRequestDTO request) {
        var model = modelRepository
                .findByIdForUpdate(modelId)
                .orElseThrow(() -> new EntityNotFoundException("LlmModel", modelId));
        var price = priceRepository
                .findByIdAndModelId(priceId, model.getId())
                .orElseThrow(() -> new EntityNotFoundException("model price", priceId));
        var read = request.per1mCacheReadUsd();
        var write = request.per1mCacheWriteUsd();
        if (read == null && write == null) throw new InvalidInputException("Enter at least one missing cache rate.");
        if (price.getPricingMode() != PricingMode.PRICED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only a price per million tokens can have cache rates.");
        }
        if ((read != null && price.getPer1mCacheReadUsd() != null)
                || (write != null && price.getPer1mCacheWriteUsd() != null)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "A saved cache rate cannot change. Reload the price.");
        }
        LlmPriceValidation.validate(
                price.getPricingMode(),
                price.getPer1mInputUsd(),
                price.getPer1mOutputUsd(),
                read != null ? read : price.getPer1mCacheReadUsd(),
                write != null ? write : price.getPer1mCacheWriteUsd(),
                price.getNote());
        if (read != null) price.setPer1mCacheReadUsd(read);
        if (write != null) price.setPer1mCacheWriteUsd(write);
        if (!llmModelAudit.adminAction(
                new AdminAction.ModelPriceCompleted(modelId, priceId, read != null, write != null))) {
            throw new ConfigAuditUnavailableException("Could not record the model price repair.");
        }
        events.publishEvent(new LlmModelPriceCompletedEvent(priceId));
        return price;
    }

    private static void validatePriceRequest(UpdateLlmModelPriceRequestDTO request) {
        LlmPriceValidation.validate(
                request.pricingMode(),
                request.per1mInputUsd(),
                request.per1mOutputUsd(),
                request.per1mCacheReadUsd(),
                request.per1mCacheWriteUsd(),
                request.note());
    }

    /** Replaces the model's grant set with exactly the requested workspaces. */
    @Transactional
    public LlmModel updateSharing(Long modelId, UpdateLlmModelSharingRequestDTO request) {
        LlmModel model = modelRepository
                .findByIdForUpdate(modelId)
                .orElseThrow(() -> new EntityNotFoundException("LlmModel", modelId));

        List<LlmModelWorkspaceGrant> existing = grantRepository.findByIdModelId(modelId);

        if (request.visibility() == ModelVisibility.PUBLIC) {
            if (!existing.isEmpty()) {
                grantRepository.deleteAll(existing);
            }
        } else {
            Set<Long> requested =
                    request.workspaceIds() != null ? new LinkedHashSet<>(request.workspaceIds()) : Set.of();
            assertWorkspacesExist(requested);

            Set<Long> existingWorkspaceIds = existing.stream()
                    .map(grant -> grant.getId().getWorkspaceId())
                    .collect(Collectors.toSet());

            List<LlmModelWorkspaceGrant> toRemove = existing.stream()
                    .filter(grant -> !requested.contains(grant.getId().getWorkspaceId()))
                    .toList();
            if (!toRemove.isEmpty()) {
                grantRepository.deleteAll(toRemove);
            }

            Instant now = Instant.now();
            List<LlmModelWorkspaceGrant> toAdd = requested.stream()
                    .filter(workspaceId -> !existingWorkspaceIds.contains(workspaceId))
                    .map(workspaceId -> {
                        LlmModelWorkspaceGrant grant = new LlmModelWorkspaceGrant(modelId, workspaceId);
                        grant.setGrantedAt(now);
                        return grant;
                    })
                    .toList();
            if (!toAdd.isEmpty()) {
                grantRepository.saveAll(toAdd);
            }
        }

        model.setVisibility(request.visibility());
        LlmModel saved = modelRepository.save(model);
        int workspaceCount = request.visibility() == ModelVisibility.GRANTED && request.workspaceIds() != null
                ? new LinkedHashSet<>(request.workspaceIds()).size()
                : 0;
        llmModelAudit.adminAction(new AdminAction.ModelSharingChanged(
                modelId, saved.getVisibility().name(), workspaceCount));
        return saved;
    }

    private void assertWorkspacesExist(Set<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) {
            return;
        }
        Set<Long> found = workspaceSummaries.findTeamIds(workspaceIds);
        Set<Long> unknown = new LinkedHashSet<>(workspaceIds);
        unknown.removeAll(found);
        if (!unknown.isEmpty()) {
            throw new InvalidInputException("One of the chosen workspaces no longer exists. Reload and choose again.");
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value != null && value.isBlank() ? null : value;
    }

    private static boolean isUpstreamIdConflict(DataIntegrityViolationException e) {
        return DataIntegrityViolationConstraints.hasName(e, "ux_llm_model_connection_upstream");
    }
}
