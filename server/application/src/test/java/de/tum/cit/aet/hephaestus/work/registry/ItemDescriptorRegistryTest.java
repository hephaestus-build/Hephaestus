package de.tum.cit.aet.hephaestus.work.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.OccasionKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class ItemDescriptorRegistryTest extends BaseUnitTest {
    private final ItemDescriptorRegistry registry = new ItemDescriptorRegistry(List.of());

    @Test
    void shouldRefuseAnUnknownKindBeforeAuthoring() {
        var kind = new ItemKind("custom.work");
        assertThatThrownBy(() -> registry.require(kind)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldLetTheFollowUpOfCarriedPracticesJoinTheQuietWindowAsAContinuingOccasion() {
        var kind = new ItemKind("github.pull_request");
        assertThat(registry.occasion(kind, ItemEventName.carried(kind))).isEqualTo(OccasionKind.CONTINUING);
    }
}
