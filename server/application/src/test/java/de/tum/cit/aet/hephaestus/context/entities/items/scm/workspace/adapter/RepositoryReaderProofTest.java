package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.access.scm.RepositoryReadAccessAdapter;
import de.tum.cit.aet.hephaestus.context.access.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.access.spi.ToolRepositoryAccess.AvailableMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepository.FeatureLevels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositories;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RepositoryReaderProofTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private final ToolRepositories repositories = mock();
    private final ToolRepositoryAccess confirmations = mock();
    private final AccountIdentityQuery identities = mock();
    private final IdentityProviderLookup providers = mock();
    private final PublicRepositoryVisibility visibility = mock();
    private final RepositoryReadAccessAdapter access = new RepositoryReadAccessAdapter(
            new RepositoryMonitors(List.of(repositories)),
            List.of(confirmations),
            visibility,
            identities,
            providers,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void monitor() {
        when(visibility.maxAgeSeconds()).thenReturn(60.0);
        stored(false, false, null);
        when(confirmations.availableMonitors(1))
                .thenReturn(List.of(new AvailableMonitor(5L, 3L, false, 7L, 1L, null, NOW.minusSeconds(12), false)));
    }

    private void stored(boolean isPublic, boolean isPrivate, @Nullable Instant readersListedAt) {
        when(repositories.repositories(1))
                .thenReturn(List.of(new MonitoredRepository(
                        5L,
                        7L,
                        2L,
                        3L,
                        4L,
                        "lab/api",
                        null,
                        isPublic,
                        isPrivate,
                        readersListedAt,
                        new FeatureLevels(Set.of(), Set.of(), null))));
    }

    @Test
    void publicGrantFollowsTheImportAndTimesOutAtTheOriginalDeadline() {
        stored(true, false, null);
        var observed = NOW.minusSeconds(42);
        when(confirmations.availableMonitors(1))
                .thenReturn(List.of(new AvailableMonitor(5, 3, true, 7, 1, observed, null, false)));
        var grant = access.proof(1, 7, 2, 6).orElseThrow();
        assertThat(grant.expiresAt()).isEqualTo(NOW.plusSeconds(18));
        assertThat(access.proof(1, 8, 2, 6)).isEmpty();
        when(confirmations.availableMonitors(1))
                .thenReturn(List.of(new AvailableMonitor(5, 3, true, 7, 2, observed, null, false)));
        assertThat(access.proof(1, 7, 2, 6).orElseThrow().dependency()).isNotEqualTo(grant.dependency());
        when(confirmations.availableMonitors(1))
                .thenReturn(List.of(new AvailableMonitor(5, 3, true, 7, 2, NOW.minusSeconds(60), null, false)));
        assertThat(access.proof(1, 7, 2, 6)).isEmpty();
        verifyNoInteractions(identities, providers);
    }

    @Test
    void privateGrantRequiresTheCurrentListingAndUsesItsTime() {
        stored(false, true, null);
        when(identities.activeLinksForAccounts(Set.of(6L)))
                .thenReturn(Map.of(6L, List.of(new IdentityView(10L, 4L, "15", ""))));
        when(providers.findById(4L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://github.com")));
        when(confirmations.listingEveryReader(1, 4, Set.of(5L), Set.of(15L)))
                .thenReturn(Set.of(5L))
                .thenReturn(Set.of());
        assertThat(access.proof(1, 7, 2, 6).orElseThrow().expiresAt()).isEqualTo(NOW.plusSeconds(48));
        assertThat(access.proof(1, 7, 2, 6)).isEmpty();
    }

    @Test
    void shouldRequireCurrentProofWhenTheProviderMarksTheRepositoryPublic() {
        stored(true, false, NOW.plusNanos(1));
        assertThat(access.confirmedFor(1, 6)).isEmpty();
        verifyNoInteractions(identities, providers);
    }

    @Test
    void shouldSkipTheListingWhenNoAccountWasSupplied() {
        stored(false, true, null);
        assertThat(access.confirmedForAll(1, List.of(2L), List::of)).isEmpty();
        verifyNoInteractions(identities, providers);
        verify(confirmations).availableMonitors(1);
        verifyNoMoreInteractions(confirmations);
    }

    @Test
    void shouldSkipTheListingWhenTheProviderHasNoRoleThatReadsCode() {
        stored(false, true, null);
        when(identities.activeLinksForAccounts(Set.of(6L)))
                .thenReturn(Map.of(6L, List.of(new IdentityView(10L, 4L, "15", ""))));
        when(providers.findById(4L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        4L, IdentityProviderType.OUTLINE, "https://wiki.example.com")));
        assertThat(access.confirmedFor(1, 6)).isEmpty();
        verify(confirmations).availableMonitors(1);
        verifyNoMoreInteractions(confirmations);
    }

    @Test
    void shouldReadTheListingOnceForNumericLinksOutsideATeamOnAGitProvider() {
        stored(false, true, null);
        when(identities.activeLinksForAccounts(Set.of(6L)))
                .thenReturn(Map.of(
                        6L,
                        List.of(
                                new IdentityView(10L, 7L, "user", ""),
                                new IdentityView(11L, 8L, "12", "team"),
                                new IdentityView(12L, 9L, "13", ""),
                                new IdentityView(13L, 10L, "14", ""),
                                new IdentityView(14L, 4L, "15", ""))));
        when(providers.findById(9L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        9L, IdentityProviderType.OUTLINE, "https://wiki.example.com")));
        when(providers.findById(10L)).thenReturn(Optional.empty());
        when(providers.findById(4L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://github.com")));
        when(confirmations.listingEveryReader(1, 4, Set.of(5L), Set.of(15L))).thenReturn(Set.of(5L));
        assertThat(access.confirmedFor(1, 6)).containsExactly(2L);
        verify(identities).activeLinksForAccounts(Set.of(6L));
        verify(providers).findById(4L);
        verify(providers).findById(9L);
        verify(providers).findById(10L);
        verify(confirmations).availableMonitors(1);
        verify(confirmations).listingEveryReader(1, 4, Set.of(5L), Set.of(15L));
        verifyNoMoreInteractions(identities, providers, confirmations);
    }
}
