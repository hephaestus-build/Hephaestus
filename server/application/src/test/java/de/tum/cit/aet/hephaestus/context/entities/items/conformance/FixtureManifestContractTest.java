package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import java.util.List;

// This fixture must pass the shared suite without special overrides.
class FixtureManifestContractTest extends IntegrationManifestContractTest {

    @Override
    protected IntegrationManifest manifest() {
        return FixtureIntegration.manifest();
    }

    @Override
    protected List<ItemDescriptor> descriptors() {
        return List.of(FixtureIntegration.descriptor());
    }
}
