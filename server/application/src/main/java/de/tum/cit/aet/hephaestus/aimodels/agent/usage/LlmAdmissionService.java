package de.tum.cit.aet.hephaestus.aimodels.agent.usage;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.integration.core.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ModelBindingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.WorkspaceModelAssignmentRepository;
import java.math.BigDecimal;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Revalidates a binding and freezes its authoritative catalog price before provider work begins. */
@Service
@RequiredArgsConstructor
public class LlmAdmissionService {

    private final LlmModelResolver resolver;
    private final WorkspaceModelAssignmentRepository bindingRepository;
    private final LlmModelPriceRepository priceRepository;
    private final LlmModelRepository modelRepository;
    private final WorkspaceLlmModelRepository workspaceModelRepository;

    /** Admit a per-purpose binding: row-lock it (against activation/reprice) and freeze its price. */
    @Transactional
    public AdmittedLlmModel admit(WorkspaceModelAssignment binding) {
        WorkspaceModelAssignment locked = binding.getId() != null
                ? bindingRepository
                        .findByWorkspaceIdAndIdForUpdate(binding.getWorkspace().getId(), binding.getId())
                        .orElseThrow(LlmAdmissionService::modelUnavailable)
                : binding;
        return admitLocked(locked);
    }

    /**
     * {@link #admit} for a model whose loss must not fail the caller's work. An exception that leaves a
     * transactional bean, such as the resolver, marks the joined transaction rollback-only. So this
     * method checks availability first and turns only its own refusals into empty.
     */
    @Transactional
    public Optional<AdmittedLlmModel> admitIfAvailable(WorkspaceModelAssignment binding) {
        WorkspaceModelAssignment locked = binding.getId() != null
                ? bindingRepository
                        .findByWorkspaceIdAndIdForUpdate(binding.getWorkspace().getId(), binding.getId())
                        .orElse(null)
                : binding;
        if (locked == null || !resolver.isAvailable(locked)) {
            return Optional.empty();
        }
        try {
            return Optional.of(admitLocked(locked));
        } catch (LlmModelUnavailableException unavailable) {
            return Optional.empty();
        }
    }

    private static LlmModelUnavailableException modelUnavailable() {
        return new LlmModelUnavailableException("The configured model is not available");
    }

    private AdmittedLlmModel admitLocked(ModelBindingSource locked) {
        if (!locked.isEnabled()) {
            throw modelUnavailable();
        }
        // The same row lock is taken by activation/repricing, so admission never observes an
        // activation/reprice half-state.
        if (locked.getInstanceModel() != null) {
            if (modelRepository
                    .findByIdForUpdate(locked.getInstanceModel().getId())
                    .isEmpty()) {
                throw modelUnavailable();
            }
        } else if (locked.getWorkspaceModel() != null) {
            if (workspaceModelRepository
                    .findByIdAndWorkspaceIdForUpdate(
                            locked.getWorkspaceModel().getId(),
                            locked.getWorkspace().getId())
                    .isEmpty()) {
                throw modelUnavailable();
            }
        }
        var resolved = resolver.resolve(locked);
        var ref = resolver.connectionRef(locked);
        if (ref.scope() == null || ref.modelId() == null || ref.workspaceId() == null) {
            throw modelUnavailable();
        }
        LlmPriceSnapshot price = switch (ref.scope()) {
            case INSTANCE -> instancePrice(ref.modelId());
            case WORKSPACE -> workspacePrice(ref.modelId(), ref.workspaceId());
        };
        return new AdmittedLlmModel(resolved, ref, price);
    }

    /** Freezes the price of instance work that has no workspace binding or run. */
    @Transactional
    public InstanceCharge admitInstance(long modelId) {
        var model = modelRepository.findByIdForUpdate(modelId).orElseThrow(LlmAdmissionService::modelUnavailable);
        if (!model.isEnabled() || !model.getConnection().isEnabled()) throw modelUnavailable();
        return new InstanceCharge(model.getUpstreamModelId(), instancePrice(modelId));
    }

    public record InstanceCharge(String model, LlmPriceSnapshot price) {}

    public record ProbeCharge(String model, LlmPriceSnapshot price) {}

    /** Probe admission freezes the catalog identity and rates even before the administrator enables the model. */
    @Transactional
    public ProbeCharge admitProbe(LlmModelResolver.ConnectionRef ref) {
        Long modelId = ref.modelId();
        if (modelId == null) throw modelUnavailable();
        if (ref.scope() == UsageFundingSource.INSTANCE && ref.workspaceId() == null) {
            var model = modelRepository.findByIdForUpdate(modelId).orElseThrow(LlmAdmissionService::modelUnavailable);
            if (!model.getConnection().getId().equals(ref.connectionId())) throw modelUnavailable();
            var price = priceRepository
                    .findByModelIdAndEffectiveToIsNull(modelId)
                    .map(value -> new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            probePricingState(value.getPricingMode()),
                            value.getId(),
                            null,
                            value.getPer1mInputUsd(),
                            value.getPer1mOutputUsd(),
                            value.getPer1mCacheReadUsd(),
                            value.getPer1mCacheWriteUsd()))
                    .orElseGet(LlmPriceSnapshot::unpricedInstance);
            return new ProbeCharge(model.getUpstreamModelId(), price);
        }
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.WORKSPACE && workspaceId != null) {
            var model = workspaceModelRepository
                    .findByIdAndWorkspaceIdForUpdate(modelId, workspaceId)
                    .orElseThrow(LlmAdmissionService::modelUnavailable);
            if (!model.getConnection().getId().equals(ref.connectionId())) throw modelUnavailable();
            return new ProbeCharge(
                    model.getUpstreamModelId(),
                    new LlmPriceSnapshot(
                            UsageFundingSource.WORKSPACE,
                            probePricingState(model.getPricingMode()),
                            null,
                            modelId,
                            model.getPer1mInputUsd(),
                            model.getPer1mOutputUsd(),
                            model.getPer1mCacheReadUsd(),
                            model.getPer1mCacheWriteUsd()));
        }
        throw modelUnavailable();
    }

    /**
     * Freezes the model and rates of a call on a workspace's route that has no binding row or run of its own: a mentor
     * attempt's call on the route its attempt froze. The model must still be enabled on the route's connection.
     */
    @Transactional
    public ProbeCharge admitRoute(LlmModelResolver.ConnectionRef ref) {
        Long modelId = ref.modelId();
        Long workspaceId = ref.workspaceId();
        if (modelId == null || workspaceId == null) throw modelUnavailable();
        if (ref.scope() == UsageFundingSource.INSTANCE) {
            var model = modelRepository.findByIdForUpdate(modelId).orElseThrow(LlmAdmissionService::modelUnavailable);
            if (!model.isEnabled()
                    || !model.getConnection().isEnabled()
                    || !model.getConnection().getId().equals(ref.connectionId())) throw modelUnavailable();
            return new ProbeCharge(model.getUpstreamModelId(), instancePrice(modelId));
        }
        if (ref.scope() == UsageFundingSource.WORKSPACE) {
            var model = workspaceModelRepository
                    .findByIdAndWorkspaceIdForUpdate(modelId, workspaceId)
                    .orElseThrow(LlmAdmissionService::modelUnavailable);
            if (!model.isEnabled()
                    || !model.getConnection().isEnabled()
                    || !model.getConnection().getId().equals(ref.connectionId())) throw modelUnavailable();
            return new ProbeCharge(model.getUpstreamModelId(), workspacePrice(modelId, workspaceId));
        }
        throw modelUnavailable();
    }

    private static UsagePricingState probePricingState(PricingMode mode) {
        return switch (mode) {
            case PRICED -> UsagePricingState.PRICED;
            case NO_CHARGE -> UsagePricingState.NO_CHARGE;
            case UNPRICED -> UsagePricingState.UNPRICED;
        };
    }

    private LlmPriceSnapshot instancePrice(Long modelId) {
        return priceRepository
                .findByModelIdAndEffectiveToIsNull(modelId)
                .map(LlmAdmissionService::instanceSnapshot)
                .orElseThrow(() -> new LlmModelUnavailableException("The configured model has no usable price"));
    }

    /**
     * The rates of an instance model's price row, as a call freezes them.
     *
     * @throws LlmModelUnavailableException for an unpriced row, which has no usable price
     */
    public static LlmPriceSnapshot instanceSnapshot(LlmModelPrice price) {
        return snapshot(price.getPricingMode(), UsageFundingSource.INSTANCE, price.getId(), null, price);
    }

    private LlmPriceSnapshot workspacePrice(Long modelId, Long workspaceId) {
        WorkspaceLlmModel model = workspaceModelRepository
                .findByIdAndWorkspaceId(modelId, workspaceId)
                .orElseThrow(LlmAdmissionService::modelUnavailable);
        return snapshot(model.getPricingMode(), UsageFundingSource.WORKSPACE, null, model.getId(), model);
    }

    private static LlmPriceSnapshot snapshot(
            PricingMode mode,
            UsageFundingSource source,
            @Nullable Long priceId,
            @Nullable Long workspaceModelId,
            LlmModelPrice price) {
        return snapshot(
                mode,
                source,
                priceId,
                workspaceModelId,
                price.getPer1mInputUsd(),
                price.getPer1mOutputUsd(),
                price.getPer1mCacheReadUsd(),
                price.getPer1mCacheWriteUsd());
    }

    private static LlmPriceSnapshot snapshot(
            PricingMode mode,
            UsageFundingSource source,
            @Nullable Long priceId,
            @Nullable Long workspaceModelId,
            WorkspaceLlmModel model) {
        return snapshot(
                mode,
                source,
                priceId,
                workspaceModelId,
                model.getPer1mInputUsd(),
                model.getPer1mOutputUsd(),
                model.getPer1mCacheReadUsd(),
                model.getPer1mCacheWriteUsd());
    }

    private static LlmPriceSnapshot snapshot(
            PricingMode mode,
            UsageFundingSource source,
            @Nullable Long priceId,
            @Nullable Long workspaceModelId,
            @Nullable BigDecimal input,
            @Nullable BigDecimal output,
            @Nullable BigDecimal cacheRead,
            @Nullable BigDecimal cacheWrite) {
        UsagePricingState state = switch (mode) {
            case PRICED -> UsagePricingState.PRICED;
            case NO_CHARGE -> UsagePricingState.NO_CHARGE;
            case UNPRICED -> throw new LlmModelUnavailableException("The configured model has no usable price");
        };
        return new LlmPriceSnapshot(source, state, priceId, workspaceModelId, input, output, cacheRead, cacheWrite);
    }
}
