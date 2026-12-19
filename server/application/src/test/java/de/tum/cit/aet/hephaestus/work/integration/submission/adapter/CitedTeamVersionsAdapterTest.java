package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions.State;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.CitedTeamVersions.Ref;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CitedTeamVersionsAdapterTest extends BaseUnitTest {
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final CitedTeamVersionsAdapter adapter = new CitedTeamVersionsAdapter(versions);

    // A decision may cite only an available version: an ended or unknown one refuses the write.
    @Test
    void shouldHoldTheSameVersionAndAdmitOnlyAnAvailableOne() {
        UUID available = UUID.randomUUID();
        UUID ended = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        when(versions.hold(2L, new SubmittedVersions.Ref(5L, available))).thenReturn(State.AVAILABLE);
        when(versions.hold(2L, new SubmittedVersions.Ref(5L, ended))).thenReturn(State.ENDED);
        when(versions.hold(2L, new SubmittedVersions.Ref(5L, unknown))).thenReturn(State.UNKNOWN);

        assertThat(adapter.holdAvailable(2L, new Ref(5L, available))).isTrue();
        assertThat(adapter.holdAvailable(2L, new Ref(5L, ended))).isFalse();
        assertThat(adapter.holdAvailable(2L, new Ref(5L, unknown))).isFalse();
    }

    @Test
    void shouldReturnTheItemOfEachStoredVersion() {
        UUID version = UUID.randomUUID();
        when(versions.itemsOf(2L, List.of(version))).thenReturn(Map.of(version, 5L));

        assertThat(adapter.itemsOf(2L, List.of(version))).containsExactly(Map.entry(version, 5L));
    }
}
