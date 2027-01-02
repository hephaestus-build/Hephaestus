package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.validation.WorkspaceSlugValidator;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WorkspaceSlugServiceTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(strings = {"docs", "pr123", "a", "ab", "über/team", "--", "team-", "xn--example"})
    void shouldAllocateAssignableLabelWhenProviderNameIsNotASafeWorkspaceAddress(String desired) {
        var service = new WorkspaceSlugService(
                mock(WorkspaceRepository.class),
                mock(WorkspaceSlugHistoryRepository.class),
                mock(WorkspaceSlugReservationRepository.class),
                mock(WorkspaceNamespaceReservation.class));
        assertThat(WorkspaceSlugValidator.isAssignable(service.allocate(desired, "installation")))
                .isTrue();
        assertThat(WorkspaceSlugValidator.isAssignable(service.allocate(desired.repeat(100), "installation")))
                .isTrue();
    }

    @Test
    void shouldPreserveProviderNameWhenPrefixIsNotPunycode() {
        var service = new WorkspaceSlugService(
                mock(WorkspaceRepository.class),
                mock(WorkspaceSlugHistoryRepository.class),
                mock(WorkspaceSlugReservationRepository.class),
                mock(WorkspaceNamespaceReservation.class));
        assertThat(service.allocate("xn-project", "installation")).isEqualTo("xn-project");
    }

    @Test
    void shouldRejectAvailabilityWhenSlugReservationSurvivesWorkspaceDeletion() {
        var reservations = mock(WorkspaceSlugReservationRepository.class);
        when(reservations.existsByIdSlug("deleted-team")).thenReturn(true);
        var service = new WorkspaceSlugService(
                mock(WorkspaceRepository.class),
                mock(WorkspaceSlugHistoryRepository.class),
                reservations,
                mock(WorkspaceNamespaceReservation.class));
        assertThat(service.isAvailable("deleted-team")).isFalse();
        assertThat(service.allocate("deleted-team", "other-installation")).isNotEqualTo("deleted-team");
    }

    @Test
    void shouldRejectAvailabilityWhenAnErasedNamespaceReservesTheSlug() {
        var storedSecrets = mock(StoredSystemSecrets.class);
        when(storedSecrets.find(WorkspaceNamespaceReservation.KEY_NAME)).thenReturn(Optional.of(new byte[32]));
        var erased = new WorkspaceNamespaceReservation(storedSecrets);
        String token = erased.slugToken("ada");
        var reservations = mock(WorkspaceSlugReservationRepository.class);
        when(reservations.existsByIdSlug(anyString())).thenAnswer(call -> token.equals(call.getArgument(0)));
        var service = new WorkspaceSlugService(
                mock(WorkspaceRepository.class), mock(WorkspaceSlugHistoryRepository.class), reservations, erased);

        assertThat(token).startsWith("~").doesNotContain("ada");
        assertThat(service.isAvailable("ada")).isFalse();
        assertThat(service.isAvailable("grace")).isTrue();
    }
}
