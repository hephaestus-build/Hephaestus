package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ModelChargesTest extends BaseUnitTest {
    private final LlmModelPriceRepository prices = mock(LlmModelPriceRepository.class);
    private final WorkspaceLlmModelRepository workspaceModels = mock(WorkspaceLlmModelRepository.class);
    private final ModelCharges charges = new ModelCharges(prices, workspaceModels);

    private static ModelRoute route(UsageFundingSource funding) {
        return new ModelRoute(42L, 5L, funding, DataHandlingTier.CLOUD, new ModelTarget(funding, 8L, 9L, 42L));
    }

    @ParameterizedTest
    @CsvSource({"PRICED, false", "NO_CHARGE, true", "UNPRICED, false"})
    void shouldUseTheOpenPriceWhenTheModelBelongsToTheInstance(PricingMode mode, boolean free) {
        var price = new LlmModelPrice();
        price.setPricingMode(mode);
        when(prices.findByModelIdAndEffectiveToIsNull(9L)).thenReturn(Optional.of(price));

        assertThat(charges.free(route(UsageFundingSource.INSTANCE))).isEqualTo(free);
        verifyNoInteractions(workspaceModels);
    }

    @Test
    void shouldTreatTheCallAsPaidWhenTheInstanceModelHasNoOpenPrice() {
        when(prices.findByModelIdAndEffectiveToIsNull(9L)).thenReturn(Optional.empty());

        assertThat(charges.free(route(UsageFundingSource.INSTANCE))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"PRICED, false", "NO_CHARGE, true", "UNPRICED, false"})
    void shouldUseTheWorkspaceModelsPricingModeWhenTheWorkspacePays(PricingMode mode, boolean free) {
        var model = new WorkspaceLlmModel();
        model.setPricingMode(mode);
        when(workspaceModels.findByIdAndWorkspaceId(9L, 42L)).thenReturn(Optional.of(model));

        assertThat(charges.free(route(UsageFundingSource.WORKSPACE))).isEqualTo(free);
        verifyNoInteractions(prices);
    }

    @Test
    void shouldTreatTheCallAsPaidWhenTheWorkspaceModelIsMissing() {
        when(workspaceModels.findByIdAndWorkspaceId(9L, 42L)).thenReturn(Optional.empty());

        assertThat(charges.free(route(UsageFundingSource.WORKSPACE))).isFalse();
    }

    @Test
    void shouldTreatTheCallAsPaidWhenTheRouteNamesNoModel() {
        var route = new ModelRoute(42L, 5L, UsageFundingSource.INSTANCE, DataHandlingTier.CLOUD, ModelTarget.NONE);

        assertThat(charges.free(route)).isFalse();
        verifyNoInteractions(prices, workspaceModels);
    }
}
