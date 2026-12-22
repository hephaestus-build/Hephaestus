package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActiveConnectionGuardTest extends BaseUnitTest {

    @Test
    void shouldNameExactlyOneActiveWorkspaceAndRefuseAnAmbiguousProviderInstance() {
        var connections = mock(ConnectionRepository.class);
        var guard = new ActiveConnectionGuard(connections);
        when(connections.findWorkspaceIdsByKindAndProviderAccountIdAndState(
                        eq(IntegrationKind.SLACK), eq("T1"), eq(IntegrationState.ACTIVE), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(1L))
                .thenReturn(List.of(1L, 2L));

        assertThat(guard.findOwner(IntegrationKind.SLACK, "T1")).isEmpty();
        assertThat(guard.findOwner(IntegrationKind.SLACK, "T1")).contains(1L);
        assertThat(guard.findOwner(IntegrationKind.SLACK, "T1")).isEmpty();
    }
}
