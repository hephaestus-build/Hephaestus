package de.tum.cit.aet.hephaestus.integration.core.framework;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Adding a copy capability requires a validation rule even when no enabled integration declares it.
class ReviewContractLaneRulesTest extends BaseUnitTest {

    @Test
    @DisplayName("every feedback lane is either deliverable with a capability or reserved to Hephaestus")
    void everyFeedbackLaneIsClassified() {
        Set<CopyCapability> unclassified = EnumSet.allOf(CopyCapability.class);
        unclassified.removeAll(ReviewContractValidator.LANE_CAPABILITIES.keySet());
        unclassified.removeAll(ReviewContractValidator.HEPHAESTUS_OWNED_LANES);

        assertThat(unclassified)
                .as("add each lane to LANE_CAPABILITIES or HEPHAESTUS_OWNED_LANES in" + " ReviewContractValidator")
                .isEmpty();
    }

    @Test
    @DisplayName("no lane is both vendor-deliverable and reserved to Hephaestus")
    void noLaneIsClassifiedTwice() {
        assertThat(ReviewContractValidator.LANE_CAPABILITIES.keySet())
                .as("a lane a vendor can be required to hold a capability for cannot also be"
                        + " unreachable to vendors")
                .doesNotContainAnyElementsOf(ReviewContractValidator.HEPHAESTUS_OWNED_LANES);
    }
}
