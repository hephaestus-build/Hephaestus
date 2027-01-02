package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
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
