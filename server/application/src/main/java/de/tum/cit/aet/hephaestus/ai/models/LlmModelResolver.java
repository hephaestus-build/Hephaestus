package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelNames;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves a {@link ModelBindingSource} binding to the effective {@link ResolvedLlmModel} the runtime
 * needs, collapsing the two catalog scopes (instance vs workspace BYO) behind one shape. A
 * credential is read only for one call: {@link #resolveCallCredential} for a run and {@link #resolveProbeCredential} to
 * check a model.
 */
@Service
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class LlmModelResolver implements RunModelNames {
    private final LlmModelRepository llmModelRepository;
    private final WorkspaceLlmModelRepository workspaceLlmModelRepository;
    private final LlmModelWorkspaceGrantRepository grantRepository;
    private final SystemSecrets secrets;
    private final LlmKeyRefusals keyRefusals;
    private final OwnerScope owners;

    @Transactional(readOnly = true)
    public ResolvedLlmModel resolve(ModelBindingSource config) {
        var model = availableModel(config);
        if (model == null) throw unavailable();
        return model;
    }

    /** Names the current model only while it is visible to the workspace. */
    @Override
    @Transactional(readOnly = true)
    public String recordedModelName(long workspaceId, String reference, @Nullable String recordedName) {
        owners.keepWorkspaceJob(workspaceId);
        boolean hasRecordedName = recordedName != null && !recordedName.isBlank() && !recordedName.equals(reference);
        String fallback = hasRecordedName ? Objects.requireNonNull(recordedName) : "Model is no longer set up";
        var parts = reference.split(":", 2);
        if (parts.length != 2) return fallback;
        long id;
        try {
            id = Long.parseLong(parts[1]);
        } catch (NumberFormatException malformed) {
            return fallback;
        }
        return switch (parts[0]) {
            case "instance" ->
                llmModelRepository
                        .findVisibleById(id, workspaceId)
                        .map(model ->
                                !hasRecordedName || model.getUpstreamModelId().equals(recordedName)
                                        ? model.getDisplayName()
                                        : fallback)
                        .orElse(fallback);
            case "workspace" ->
                workspaceLlmModelRepository
                        .findByIdAndWorkspaceId(id, workspaceId)
                        .map(model ->
                                !hasRecordedName || model.getUpstreamModelId().equals(recordedName)
                                        ? model.getDisplayName()
                                        : fallback)
                        .orElse(fallback);
            default -> fallback;
        };
    }

    /** Resolves a selected binding whose model may have become unavailable since selection. */
    @Transactional(readOnly = true)
    public @Nullable ResolvedLlmModel resolveIfAvailable(ModelBindingSource config) {
        return availableModel(config);
    }

    private @Nullable ResolvedLlmModel availableModel(ModelBindingSource config) {
        LlmModel instance = config.getInstanceModel();
        if (instance != null) {
            if (!isUsable(instance, config.getWorkspaceId()) || !matchesTier(config, instance.getDataHandlingTier())) {
                return null;
            }
            return resolved(instance);
        }
        WorkspaceLlmModel byo = config.getWorkspaceModel();
        if (byo != null) {
            if (!isUsable(byo, config.getWorkspaceId()) || !matchesTier(config, byo.getDataHandlingTier())) {
                return null;
            }
            WorkspaceLlmConnection c = byo.getConnection();
            return new ResolvedLlmModel(
                    c.getBaseUrl(),
                    c.getApiProtocol().wire(),
                    byo.getUpstreamModelId(),
                    byo.limits().contextWindow(),
                    byo.limits().maxOutputTokens(),
                    byo.getReasoningEffort(),
                    Boolean.TRUE.equals(byo.getForcedToolChoice()),
                    byo.getImageTokens());
        }
        throw new IllegalStateException("The binding does not reference a model");
    }

    /**
     * The same availability predicate {@link #resolve} enforces, as an answer instead of a throw, for
     * callers that only need to know whether a binding is usable.
     */
    @Transactional(readOnly = true)
    public boolean isAvailable(ModelBindingSource config) {
        LlmModel instance = config.getInstanceModel();
        if (instance != null) {
            return isUsable(instance, config.getWorkspaceId()) && matchesTier(config, instance.getDataHandlingTier());
        }
        WorkspaceLlmModel byo = config.getWorkspaceModel();
        return byo != null && isUsable(byo, config.getWorkspaceId()) && matchesTier(config, byo.getDataHandlingTier());
    }

    /**
     * The slot rule is exact: a slot holds only a model whose derived tier equals it, so a model whose
     * facts later loosen drops out of its slot instead of serving a ceiling it no longer meets. The
     * {@code UNDECLARED} slot accepts any model.
     */
    private static boolean matchesTier(ModelBindingSource source, DataHandlingTier tier) {
        return source.getDataHandlingTier() == DataHandlingTier.UNDECLARED || source.getDataHandlingTier() == tier;
    }

    @Transactional(readOnly = true)
    public Optional<DataHandlingTier> dataHandlingTier(ConnectionRef ref) {
        bind(ref);
        if (ref.modelId() == null || ref.workspaceId() == null) return Optional.empty();
        if (ref.scope() == UsageFundingSource.INSTANCE) {
            return llmModelRepository.findById(ref.modelId()).map(LlmModel::getDataHandlingTier);
        }
        if (ref.scope() != UsageFundingSource.WORKSPACE) return Optional.empty();
        return workspaceLlmModelRepository
                .findByIdAndWorkspaceId(ref.modelId(), ref.workspaceId())
                .map(WorkspaceLlmModel::getDataHandlingTier);
    }

    private boolean isUsable(LlmModel model, long workspaceId) {
        boolean visible = model.getVisibility() == ModelVisibility.PUBLIC
                || grantRepository.existsByIdModelIdAndIdWorkspaceId(model.getId(), workspaceId);
        return model.isEnabled() && model.getConnection().isEnabled() && visible;
    }

    private boolean isUsable(WorkspaceLlmModel model, long workspaceId) {
        return model.isEnabled() && model.getConnection().isEnabled() && model.getWorkspaceId() == workspaceId;
    }

    private static LlmModelUnavailableException unavailable() {
        return new LlmModelUnavailableException("The configured model is not available");
    }

    /** Freeze the connection id without its credential so {@link ConfigSnapshot} can resolve a live credential for the same provider. */
    public record ConnectionRef(
            @Nullable UsageFundingSource scope,
            @Nullable Long connectionId,
            @Nullable Long modelId,
            @Nullable Long workspaceId) {
        public static final ConnectionRef NONE = new ConnectionRef(null, null, null, null);
    }

    /**
     * The live routing + credential material of one call. Routing and credential must be resolved
     * TOGETHER from the live connection row: taking {@code baseUrl} from a job's frozen snapshot while
     * re-reading the key would send a rotated key to a since-abandoned host.
     *
     * @param apiKey {@code null} for a deliberately keyless connection (self-hosted vLLM/Ollama
     *     gateway) — the caller forwards without an auth header rather than refusing
     * @param callPoolId the model's {@link LlmCallPool}, read live so a changed pool applies to the next call
     */
    public record ProviderCredential(
            String baseUrl,
            String apiProtocol,
            LlmAuthMode authMode,
            String upstreamModelId,
            @Nullable String apiKey,
            long callPoolId) {
        /** Whether a call with this credential carries {@code storedKey}. A blank key is sent as none. */
        boolean sent(@Nullable String storedKey) {
            return Objects.equals(blankToNull(storedKey), apiKey);
        }

        @Override
        public String toString() {
            return "ProviderCredential[baseUrl=" + baseUrl + ", apiProtocol=" + apiProtocol + ", authMode=" + authMode
                    + ", upstreamModelId=" + upstreamModelId + ", apiKey=***, callPoolId=" + callPoolId + "]";
        }
    }

    @Transactional(readOnly = true)
    public ConnectionRef connectionRef(ModelBindingSource config) {
        LlmModel instance = config.getInstanceModel();
        if (instance != null) {
            return new ConnectionRef(
                    UsageFundingSource.INSTANCE,
                    instance.getConnection().getId(),
                    instance.getId(),
                    config.getWorkspaceId());
        }
        WorkspaceLlmModel byo = config.getWorkspaceModel();
        if (byo != null) {
            return new ConnectionRef(
                    UsageFundingSource.WORKSPACE, byo.getConnection().getId(), byo.getId(), config.getWorkspaceId());
        }
        return ConnectionRef.NONE;
    }

    private static ResolvedLlmModel resolved(LlmModel instance) {
        LlmConnection c = instance.getConnection();
        return new ResolvedLlmModel(
                c.getBaseUrl(),
                c.getApiProtocol().wire(),
                instance.getUpstreamModelId(),
                instance.limits().contextWindow(),
                instance.limits().maxOutputTokens(),
                instance.getReasoningEffort(),
                Boolean.TRUE.equals(instance.getForcedToolChoice()),
                instance.getImageTokens());
    }

    /** Pool-lock rechecks must read the database even when the claim already loaded the model entity. */
    @Transactional(readOnly = true)
    public @Nullable Long resolveCallPool(ConnectionRef ref) {
        bind(ref);
        Long modelId = ref.modelId();
        Long connectionId = ref.connectionId();
        if (modelId == null || connectionId == null) return null;
        if (ref.scope() == UsageFundingSource.INSTANCE)
            return llmModelRepository.findCallPoolId(modelId, connectionId).orElse(null);
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.WORKSPACE && workspaceId != null)
            return workspaceLlmModelRepository
                    .findCallPoolId(modelId, connectionId, workspaceId)
                    .orElse(null);
        return null;
    }

    /** The provider answered a call that carried {@code used} with this HTTP status. */
    public void answered(ConnectionRef ref, ProviderCredential used, int status) {
        keyRefusals.answered(ref, used, status);
    }

    /**
     * An administrator checks a model before enabling or pricing it. This path accepts only the exact catalog
     * model and connection in the authorized scope; it does not grant a workspace access to an instance model.
     */
    @Transactional(readOnly = true)
    public @Nullable ProviderCredential resolveProbeCredential(ConnectionRef ref) {
        return credential(ref);
    }

    private @Nullable ProviderCredential credential(ConnectionRef ref) {
        bind(ref);
        Long modelId = ref.modelId();
        if (modelId == null || ref.connectionId() == null) return null;
        if (ref.scope() == UsageFundingSource.INSTANCE && ref.workspaceId() == null) {
            var model = llmModelRepository.findById(modelId).orElse(null);
            if (model == null || !model.getConnection().getId().equals(ref.connectionId())) return null;
            var connection = model.getConnection();
            return new ProviderCredential(
                    connection.getBaseUrl(),
                    connection.getApiProtocol().wire(),
                    connection.getAuthMode(),
                    model.getUpstreamModelId(),
                    blankToNull(connection.apiKey(secrets)),
                    model.getCallPoolId());
        }
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.WORKSPACE && workspaceId != null) {
            var model = workspaceLlmModelRepository
                    .findByIdAndWorkspaceId(modelId, workspaceId)
                    .orElse(null);
            if (model == null || !model.getConnection().getId().equals(ref.connectionId())) return null;
            var connection = model.getConnection();
            return new ProviderCredential(
                    connection.getBaseUrl(),
                    connection.getApiProtocol().wire(),
                    connection.getAuthMode(),
                    model.getUpstreamModelId(),
                    blankToNull(connection.apiKey(secrets)),
                    model.getCallPoolId());
        }
        return null;
    }

    /** The instance's own models have no workspace. */
    private void bind(ConnectionRef ref) {
        Long workspaceId = ref.workspaceId();
        if (ref.scope() == UsageFundingSource.WORKSPACE && workspaceId != null) owners.keepWorkspaceJob(workspaceId);
    }

    /**
     * The address and key of one admitted call of a run. The caller admitted the model for its workspace in the same
     * transaction; this reads only that model on the connection that the run froze.
     */
    @Transactional(readOnly = true)
    public @Nullable ProviderCredential resolveCallCredential(ConnectionRef ref) {
        return credential(
                ref.scope() == UsageFundingSource.INSTANCE
                        ? new ConnectionRef(ref.scope(), ref.connectionId(), ref.modelId(), null)
                        : ref);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value != null && !value.isBlank() ? value : null;
    }
}
