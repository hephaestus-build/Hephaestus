package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether the model of a route is free now, which a budget that nobody chose still allows. */
@Component
@RequiredArgsConstructor
public class ModelCharges {
    private final LlmModelPriceRepository prices;
    private final WorkspaceLlmModelRepository workspaceModels;

    /**
     * Whether the route's model costs nothing: an instance model's current price, or a workspace model's pricing mode,
     * is {@code NO_CHARGE}. A model that the route does not name, or that is gone, is paid.
     */
    public boolean free(ModelRoute route) {
        Long modelId = route.target().modelId();
        if (modelId == null) return false;
        UsageFundingSource scope = Objects.requireNonNullElse(route.target().scope(), route.funding());
        PricingMode mode = switch (scope) {
            case INSTANCE ->
                prices.findByModelIdAndEffectiveToIsNull(modelId)
                        .map(LlmModelPrice::getPricingMode)
                        .orElse(PricingMode.UNPRICED);
            case WORKSPACE ->
                workspaceModels
                        .findByIdAndWorkspaceId(modelId, route.workspaceId())
                        .map(WorkspaceLlmModel::getPricingMode)
                        .orElse(PricingMode.UNPRICED);
        };
        return mode == PricingMode.NO_CHARGE;
    }
}
