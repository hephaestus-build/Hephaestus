package de.tum.cit.aet.hephaestus.workflows.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The instance admin's pools of provider capacity and the models in them. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Model capacity pools belong to the instance")
public class LlmCallPoolService {

    private final LlmCallPoolRepository pools;
    private final LlmModelRepository instanceModels;
    private final WorkspaceLlmModelRepository workspaceModels;
    private final WorkspaceSummaryQuery workspaceSummaries;

    @Transactional(readOnly = true)
    public List<LlmCallPool> list() {
        return pools.findAll(Sort.by("id"));
    }

    @Transactional(readOnly = true)
    public Optional<LlmCallPool> find(@Nullable Long id) {
        return id == null ? Optional.empty() : pools.findById(id);
    }

    /** Every model with the pool it is in, instance models first. */
    @Transactional(readOnly = true)
    public List<LlmCallPoolModelDTO> models() {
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

    private static @Nullable String host(String baseUrl) {
        try {
            return URI.create(baseUrl.strip()).getHost();
        } catch (IllegalArgumentException unparsable) {
            return null;
        }
    }
}
