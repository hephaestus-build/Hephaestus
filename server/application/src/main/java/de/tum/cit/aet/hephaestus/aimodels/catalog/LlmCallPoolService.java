package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.LlmSettingsAudit;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The instance admin's pools of provider capacity and the models in them. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Model capacity pools belong to the instance")
public class LlmCallPoolService {

    /** What the database's trigger starts the slug of a model's own pool with. */
    private static final String OWN_POOL_SLUG = "own-";

    private final LlmCallPoolRepository pools;
    private final LlmModelRepository instanceModels;
    private final WorkspaceLlmModelRepository workspaceModels;
    private final ObjectProvider<LlmSettingsAudit> audit;
    private final LlmCallPermitRepository permits;
    private final LlmCallPoolProperties properties;
    private final WorkspaceSummaryQuery workspaceSummaries;

    @Transactional(readOnly = true)
    public List<LlmCallPool> list() {
        return pools.findAll(Sort.by("id"));
    }

    @Transactional(readOnly = true)
    public Optional<LlmCallPool> find(@Nullable Long id) {
        return id == null ? Optional.empty() : pools.findById(id);
    }

    @Transactional
    public LlmCallPool create(SaveLlmCallPoolRequestDTO request) {
        if (request.slug().startsWith(OWN_POOL_SLUG))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A call pool's slug cannot start with " + OWN_POOL_SLUG + ".");
        if (pools.existsBySlug(request.slug())) throw new LlmCallPoolSlugConflictException(request.slug(), null);
        LlmCallPool pool = new LlmCallPool();
        pool.setSlug(request.slug());
        apply(pool, request);
        LlmCallPool saved;
        try {
            saved = pools.saveAndFlush(pool);
        } catch (DataIntegrityViolationException conflict) {
            throw new LlmCallPoolSlugConflictException(request.slug(), conflict);
        }
        audit(saved, "CREATED");
        return saved;
    }

    @Transactional
    public LlmCallPool update(Long id, SaveLlmCallPoolRequestDTO request) {
        LlmCallPool pool = idle(id);
        if (!pool.getSlug().equals(request.slug()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A call pool's slug cannot change.");
        apply(pool, request);
        audit(pool, "UPDATED");
        return pool;
    }

    /** Removing an idle shared pool gives each of its models a pool of its own. Active calls must close first. */
    @Transactional
    public void delete(Long id) {
        lockMembership();
        LlmCallPool pool = idle(id);
        requireShared(pool, "A model's own call pool ends with the model.");
        instanceModels.leaveCallPool(id);
        workspaceModels.leaveCallPool(id);
        permits.deleteClosed(id);
        pools.delete(pool);
        audit(pool, "DELETED");
    }

    /** Every model an instance admin can put into a pool, instance models first. */
    @Transactional(readOnly = true)
    public List<LlmCallPoolModelDTO> models() {
        return modelRows();
    }

    private List<LlmCallPoolModelDTO> modelRows() {
        List<LlmCallPoolModelDTO> models = new ArrayList<>();
        for (LlmModel model : instanceModels.findAllWithConnection()) {
            models.add(new LlmCallPoolModelDTO(
                    UsageFundingSource.INSTANCE,
                    model.getId(),
                    model.getDisplayName(),
                    model.getConnection().getDisplayName(),
                    host(model.getConnection().getBaseUrl()),
                    null,
                    model.getCallPoolId()));
        }
        List<WorkspaceLlmModel> own = workspaceModels.findAllForCallPools();
        var workspaces = workspaceSummaries.findAllByIds(
                own.stream().map(WorkspaceLlmModel::getWorkspaceId).collect(Collectors.toSet()));
        for (WorkspaceLlmModel model : own) {
            // A workspace erased between the two reads takes its models with it.
            var workspace = workspaces.get(model.getWorkspaceId());
            if (workspace == null) continue;
            models.add(new LlmCallPoolModelDTO(
                    UsageFundingSource.WORKSPACE,
                    model.getId(),
                    model.getDisplayName(),
                    model.getConnection().getDisplayName(),
                    host(model.getConnection().getBaseUrl()),
                    workspace.slug(),
                    model.getCallPoolId()));
        }
        return models;
    }

    /** Replaces the pool's models: a listed model joins it, also from another pool; an unlisted member leaves it. */
    @Transactional
    public void replaceModels(Long id, UpdateLlmCallPoolModelsRequestDTO request) {
        lockMembership();
        Set<Long> affected = new TreeSet<>();
        affected.add(id);
        for (LlmCallPoolModelDTO model : modelRows()) {
            if ((model.scope() == UsageFundingSource.INSTANCE
                            && request.instanceModelIds().contains(model.modelId()))
                    || (model.scope() == UsageFundingSource.WORKSPACE
                            && request.workspaceModelIds().contains(model.modelId()))) {
                affected.add(model.callPoolId());
            }
        }
        for (Long poolId : affected) idle(poolId);
        LlmCallPool pool = get(id);
        requireShared(pool, "A model's own call pool takes no other model. Create a pool for the models to share.");
        instanceModels.leaveCallPool(id);
        workspaceModels.leaveCallPool(id);
        join(id, request.instanceModelIds(), "LlmModel", instanceModels::joinCallPool);
        join(id, request.workspaceModelIds(), "WorkspaceLlmModel", workspaceModels::joinCallPool);
        audit(pool, "MODELS_CHANGED");
    }

    private interface Join {
        int apply(Long poolId, Collection<Long> ids);
    }

    private static void join(Long poolId, List<Long> ids, String entity, Join join) {
        Set<Long> distinct = new LinkedHashSet<>(ids);
        if (distinct.isEmpty()) return;
        // An unknown id rolls the whole change back, so the pool never holds half of what the admin chose.
        if (join.apply(poolId, distinct) != distinct.size()) {
            throw new EntityNotFoundException(entity, distinct.toString());
        }
    }

    private static void requireShared(LlmCallPool pool, String refusal) {
        if (pool.isDedicated()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, refusal);
    }

    private void lockMembership() {
        if (!pools.lockMembership()) throw new IllegalStateException("Call pool membership lock was not acquired");
    }

    private LlmCallPool idle(Long id) {
        var admission = pools.lockAdmission(id).orElseThrow(() -> new EntityNotFoundException("LlmCallPool", id));
        permits.prune(id, properties.permitLease().toSeconds());
        if (permits.countUnclosed(id) > 0 || permits.debitsLiveRateWindow(id) || admission.getCooldownMillis() > 0)
            throw new LlmCallPoolInUseException(id);
        return get(id);
    }

    private LlmCallPool get(Long id) {
        return pools.findById(id).orElseThrow(() -> new EntityNotFoundException("LlmCallPool", id));
    }

    private static void apply(LlmCallPool pool, SaveLlmCallPoolRequestDTO request) {
        pool.setDisplayName(request.displayName().strip());
        pool.setMaxConcurrentCalls(request.maxConcurrentCalls());
        pool.setRequestsPerMinute(request.requestsPerMinute());
        pool.setTokensPerMinute(request.tokensPerMinute());
        pool.setTokensPerCall(request.tokensPerCall());
        pool.setInputTokensPerMinute(request.inputTokensPerMinute());
        pool.setOutputTokensPerMinute(request.outputTokensPerMinute());
    }

    private void audit(LlmCallPool pool, String change) {
        LlmSettingsAudit settingsAudit = audit.getIfAvailable();
        if (settingsAudit != null) settingsAudit.callPoolChanged(pool.getId(), pool.getSlug(), change);
    }

    private static @Nullable String host(String baseUrl) {
        try {
            return URI.create(baseUrl.strip()).getHost();
        } catch (IllegalArgumentException unparsable) {
            return null;
        }
    }
}
