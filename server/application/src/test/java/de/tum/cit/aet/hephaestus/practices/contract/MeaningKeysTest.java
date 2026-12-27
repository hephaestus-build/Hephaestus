package de.tum.cit.aet.hephaestus.practices.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MeaningKeysTest {
    @Test
    void shouldAddOnlyTheVersionsThatExpectTheSame() {
        // The first version of key 10 is gone. Its key stays with the versions that have it.
        var keys = new MeaningKeys(Map.of(11L, 10L, 12L, 10L, 13L, 13L, 21L, 21L));

        assertThat(keys.alike(Set.of(12L))).containsExactlyInAnyOrder(11L, 12L);
        assertThat(keys.alike(Set.of(13L))).containsExactly(13L);
        assertThat(keys.alike(Set.of(12L, 21L))).containsExactlyInAnyOrder(11L, 12L, 21L);
        assertThat(keys.alike(Set.of(99L)))
                .as("a version of a practice that was not asked for")
                .containsExactly(99L);
        assertThat(keys.alike(Set.of())).isEmpty();
    }
}
