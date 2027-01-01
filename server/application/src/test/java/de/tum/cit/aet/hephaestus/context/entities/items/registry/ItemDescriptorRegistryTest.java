package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
