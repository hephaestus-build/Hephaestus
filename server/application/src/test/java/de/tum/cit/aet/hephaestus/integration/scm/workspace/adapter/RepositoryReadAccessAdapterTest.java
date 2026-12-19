package de.tum.cit.aet.hephaestus.integration.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations.AvailableMonitor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class RepositoryReadAccessAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 3L;

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    @Mock
    private RepositoryRepository repositories;

    @Mock
    private RepositoryVisibilityConfirmations confirmations;

    @Mock
    private RepositoryCollaboratorRepository collaborators;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private IdentityProviderLookup providers;

    private RepositoryReadAccessAdapter access;

    /** A repository that an available monitor covers, by what its stored copy says. */
    private record Row(
            long id,
            long providerId,
            boolean isPublic,
            @Nullable Instant readersListedAt) {}

    @BeforeEach
    void setUp() {
        PublicRepositoryVisibility visibility = mock(PublicRepositoryVisibility.class);
        when(visibility.maxAgeSeconds()).thenReturn((double) Duration.ofDays(2).toSeconds());
        access = new RepositoryReadAccessAdapter(
                repositories,
                confirmations,
                visibility,
                collaborators,
                identities,
                providers,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void monitored(Row... rows) {
        when(repositories.findMonitoredReaders(WORKSPACE))
                .thenReturn(Arrays.stream(rows)
                        .map(RepositoryReadAccessAdapterTest::stored)
                        .toList());
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(Arrays.stream(rows)
                        .map(row -> new AvailableMonitor(row.id() * 100, row.isPublic()))
                        .toList());
    }

    private record Stored(
            long getId,
            long getNativeId,
            long getProviderId,
            boolean getPublicOnProvider,
            @Nullable Instant getReadersListedAt)
            implements RepositoryRepository.MonitoredRepositoryRow {}

    private static RepositoryRepository.MonitoredRepositoryRow stored(Row row) {
        return new Stored(row.id(), row.id() * 100, row.providerId(), row.isPublic(), row.readersListedAt());
    }

    @Test
    void shouldConfirmOnlyTheRepositoriesThatEveryAccountReadsWhenEachHasALinkToTheirProvider() {
        monitored(
                new Row(5L, 7L, false, NOW),
                new Row(6L, 7L, false, NOW),
                new Row(8L, 8L, false, NOW),
                new Row(9L, 7L, false, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L, 2L)))
                .thenReturn(Map.of(
                        1L, List.of(link(7L, "101"), new IdentityView(90L, 9L, "U1", "T1")),
                        2L, List.of(link(7L, "102"), link(8L, "201"))));
        when(providers.findById(7L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        7L, IdentityProviderType.GITLAB, "https://gitlab.example.test")));
        when(collaborators.findReadByAll(
                        List.of(5L, 6L),
                        7L,
                        Set.of(101L, 102L),
                        Permission.readingWork(IdentityProviderType.GITLAB),
                        2L))
                .thenReturn(List.of(5L));

        assertThat(access.confirmedForAll(WORKSPACE, List.of(5L, 6L, 8L), () -> List.of(1L, 2L)))
                .containsExactly(5L);
        verify(collaborators, never()).findReadByAll(any(), eq(8L), any(), any(), anyLong());
    }

    @Test
    void shouldReadNoAccountWhenTheRepositoriesArePublic() {
        monitored(new Row(5L, 7L, true, null), new Row(6L, 7L, false, null));

        assertThat(access.confirmedForAll(WORKSPACE, List.of(5L, 6L), () -> {
                    throw new AssertionError("No listing needs the accounts");
                }))
                .containsExactly(5L);
    }

    @Test
    void shouldProveNothingWithAnExpiredListingOrAMonitorThatCannotReachTheRepository() {
        monitored(new Row(5L, 7L, false, NOW.minus(Duration.ofDays(2))), new Row(6L, 7L, false, NOW));
        when(confirmations.availableMonitors(WORKSPACE)).thenReturn(List.of(new AvailableMonitor(500, false)));

        assertThat(access.confirmedFor(WORKSPACE, 1L)).isEmpty();
        verify(collaborators, never()).findReadByAll(any(), anyLong(), any(), any(), anyLong());
    }

    /** An account without a link to the provider names no user there, so a listing proves nothing about it. */
    @Test
    void shouldKnowNothingAboutAnAccountWithoutALinkToTheProvider() {
        monitored(new Row(5L, 7L, false, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of());

        assertThat(access.confirmedFor(WORKSPACE, 1L)).isEmpty();
    }

    /** A role that the sync could not read proves neither that the account reads the repository nor that it does not. */
    @Test
    void shouldKnowNothingWhenTheListingNamesTheAccountWithAnUnknownRole() {
        monitored(new Row(5L, 7L, false, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of(1L, List.of(link(7L, "101"))));
        when(providers.findById(7L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITHUB, "https://github.com")));
        when(collaborators.findReadByAll(any(), eq(7L), any(), any(), anyLong()))
                .thenAnswer(call ->
                        call.<Set<Permission>>getArgument(3).contains(Permission.UNKNOWN) ? List.of(5L) : List.of());

        assertThat(access.confirmedFor(WORKSPACE, 1L)).isEmpty();
    }

    private static IdentityView link(long providerId, String providerUserKey) {
        return new IdentityView(providerId * 10, providerId, providerUserKey, "");
    }
}
