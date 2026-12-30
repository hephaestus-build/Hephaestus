package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository.FeatureAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository.Visibility;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryVisibilityConfirmations;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryVisibilityConfirmations.AvailableMonitor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.EnumSet;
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
            Visibility visibility,
            @Nullable Instant readersListedAt) {

        boolean isPublic() {
            return visibility == Visibility.PUBLIC;
        }
    }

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
        when(repositories.findMonitoredRepositories(WORKSPACE))
                .thenReturn(Arrays.stream(rows)
                        .map(RepositoryReadAccessAdapterTest::stored)
                        .toList());
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(Arrays.stream(rows)
                        .map(row -> new AvailableMonitor(
                                row.id() * 10, row.id() * 100, row.isPublic(), 7L, 1L, NOW, NOW, false))
                        .toList());
    }

    private record Stored(
            long getId,
            long getMonitorId,
            long getConnectionId,
            long getNativeId,
            long getProviderId,
            String getNameWithOwner,
            @Nullable String getDefaultBranch,
            boolean getPublicOnProvider,
            boolean getPrivateOnProvider,
            @Nullable Instant getReadersListedAt,
            @Nullable FeatureAccess getIssuesAccess,
            @Nullable FeatureAccess getMergeRequestsAccess,
            @Nullable FeatureAccess getRepositoryAccess,
            @Nullable Instant getFeatureAccessReadAt)
            implements RepositoryRepository.MonitoredRepositoryRow {}

    private static RepositoryRepository.MonitoredRepositoryRow stored(Row row) {
        return new Stored(
                row.id(),
                row.id() * 10,
                7L,
                row.id() * 100,
                row.providerId(),
                "owner/repo-" + row.id(),
                null,
                row.isPublic(),
                row.visibility() == Visibility.PRIVATE,
                row.readersListedAt(),
                null,
                null,
                null,
                null);
    }

    @Test
    void shouldConfirmOnlyTheRepositoriesThatEveryAccountReadsWhenEachHasALinkToTheirProvider() {
        monitored(
                new Row(5L, 7L, Visibility.INTERNAL, NOW),
                new Row(6L, 7L, Visibility.INTERNAL, NOW),
                new Row(8L, 8L, Visibility.INTERNAL, NOW),
                new Row(9L, 7L, Visibility.INTERNAL, NOW));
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
    void shouldNotLendPublicProofToTheSameNumberOnAnotherServer() {
        when(repositories.findMonitoredRepositories(WORKSPACE))
                .thenReturn(List.of(
                        new Stored(5, 50, 7, 42, 7, "lab/api", null, true, false, null, null, null, null, null),
                        new Stored(6, 60, 7, 42, 8, "lab/api", null, true, false, null, null, null, null, null)));
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(List.of(
                        new AvailableMonitor(50, 42, true, 7L, 1L, NOW, NOW, false),
                        new AvailableMonitor(60, 42, false, 7L, 1L, NOW, NOW, false)));

        assertThat(access.confirmedFor(WORKSPACE, 1L)).containsExactly(5L);
    }

    @Test
    void shouldKeepProofOnTheMonitorThatConfirmedTheRepository() {
        when(repositories.findMonitoredRepositories(WORKSPACE))
                .thenReturn(List.of(
                        new Stored(5, 50, 7, 42, 7, "lab/api", null, true, false, null, null, null, null, null),
                        new Stored(5, 60, 8, 42, 7, "lab/api", null, true, false, null, null, null, null, null)));
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(List.of(
                        new AvailableMonitor(50, 42, true, 7L, 1L, NOW, NOW, false),
                        new AvailableMonitor(60, 42, false, 8L, 1L, NOW, NOW, false)));

        assertThat(access.features(WORKSPACE, 1L)).isEqualTo(Map.of(new Source(7, 5), Feature.ALL));
        assertThat(access.confirmedMonitors(WORKSPACE, 8L, () -> List.of(1L))).isEmpty();
    }

    @Test
    void shouldReadNoAccountWhenTheRepositoriesArePublic() {
        monitored(new Row(5L, 7L, Visibility.PUBLIC, null), new Row(6L, 7L, Visibility.INTERNAL, null));

        assertThat(access.confirmedForAll(WORKSPACE, List.of(5L, 6L), () -> {
                    throw new AssertionError("No listing needs the accounts");
                }))
                .containsExactly(5L);
    }

    @Test
    void shouldProveNothingWithAnExpiredListingOrAMonitorThatCannotReachTheRepository() {
        monitored(
                new Row(5L, 7L, Visibility.INTERNAL, NOW.minus(Duration.ofDays(2))),
                new Row(6L, 7L, Visibility.INTERNAL, NOW));
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(List.of(new AvailableMonitor(50, 500, false, 7L, 1L, NOW, NOW, false)));

        assertThat(access.confirmedFor(WORKSPACE, 1L)).isEmpty();
        verify(collaborators, never()).findReadByAll(any(), anyLong(), any(), any(), anyLong());
    }

    /** An account without a link to the provider names no user there, so a listing proves nothing about it. */
    @Test
    void shouldKnowNothingAboutAnAccountWithoutALinkToTheProvider() {
        monitored(new Row(5L, 7L, Visibility.INTERNAL, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of());

        assertThat(access.confirmedFor(WORKSPACE, 1L)).isEmpty();
    }

    /** A role that the sync could not read proves neither that the account reads the repository nor that it does not. */
    @Test
    void shouldKnowNothingWhenTheListingNamesTheAccountWithAnUnknownRole() {
        monitored(new Row(5L, 7L, Visibility.INTERNAL, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of(1L, List.of(link(7L, "101"))));
        when(providers.findById(7L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITHUB, "https://github.com")));
        when(collaborators.findReadByAll(any(), eq(7L), any(), any(), anyLong()))
                .thenAnswer(call ->
                        call.<Set<Permission>>getArgument(3).contains(Permission.UNKNOWN) ? List.of(5L) : List.of());

        assertThat(access.confirmedFor(WORKSPACE, 1L)).isEmpty();
    }

    /**
     * A private repository has one source: the workspace's listing of its readers. Its collaborator list, however
     * recent, decides nothing, and neither does the provider's answer for a repository of another provider.
     */
    @Test
    void shouldAskTheListingOfReadersForAPrivateRepositoryAndTheCollaboratorsForAnInternalOne() {
        monitored(
                new Row(5L, 7L, Visibility.PRIVATE, null),
                new Row(6L, 7L, Visibility.PRIVATE, NOW),
                new Row(8L, 7L, Visibility.INTERNAL, NOW),
                new Row(9L, 8L, Visibility.PRIVATE, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of(1L, List.of(link(7L, "101"))));
        when(providers.findById(7L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(7L, IdentityProviderType.GITHUB, "https://github.com")));
        when(confirmations.listingEveryReader(WORKSPACE, 7L, Set.of(50L, 60L), Set.of(101L)))
                .thenReturn(Set.of(50L));
        when(collaborators.findReadByAll(
                        List.of(8L), 7L, Set.of(101L), Permission.readingWork(IdentityProviderType.GITHUB), 1L))
                .thenReturn(List.of(8L));

        assertThat(access.confirmedFor(WORKSPACE, 1L)).containsExactlyInAnyOrder(5L, 8L);
    }

    @Test
    void shouldApplyEachGitLabLevelOnlyToItsOwnFeature() {
        var key = new Source(7, 5);
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(List.of(new AvailableMonitor(50, 42, true, 7, 1, NOW, null, true)));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of(1L, List.of(link(7, "101"))));
        when(providers.findById(7L))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        7L, IdentityProviderType.GITLAB, "https://gitlab.example.test")));
        when(collaborators.findReadByAll(
                        List.of(5L), 7L, Set.of(101L), Permission.readingWork(IdentityProviderType.GITLAB), 1L))
                .thenReturn(List.of(5L));

        for (var selected : Feature.values()) {
            var others = EnumSet.complementOf(EnumSet.of(selected));
            var required = Set.of(selected);
            gitLabProject(selected, FeatureAccess.PRIVATE, NOW);
            assertThat(access.features(WORKSPACE, 1).get(key)).isEqualTo(Feature.ALL);
            assertThat(access.features(WORKSPACE, 2).get(key)).isEqualTo(others);
            assertThat(access.proof(WORKSPACE, 7, 5, 1, required)).isPresent();
            assertThat(access.proof(WORKSPACE, 7, 5, 2, required)).isEmpty();
            assertThat(access.proof(WORKSPACE, 7, 5, 2, others)).isPresent();

            for (var unavailable : Arrays.asList(FeatureAccess.DISABLED, null)) {
                gitLabProject(selected, unavailable, NOW);
                assertThat(access.features(WORKSPACE, 1).get(key)).isEqualTo(others);
                assertThat(access.features(WORKSPACE, 2).get(key)).isEqualTo(others);
                assertThat(access.proof(WORKSPACE, 7, 5, 1, required)).isEmpty();
                assertThat(access.proof(WORKSPACE, 7, 5, 2, others)).isPresent();
                assertThat(access.confirmedMonitors(WORKSPACE, 7, () -> List.of(2L)))
                        .containsExactly(50L);
                assertThat(access.confirmedForAll(WORKSPACE, List.of(5L), () -> List.of(2L)))
                        .containsExactly(5L);
            }
        }
        gitLabProject(Feature.ISSUES, FeatureAccess.ENABLED, NOW.minus(Duration.ofDays(2)));
        assertThat(access.features(WORKSPACE, 1)).isEmpty();
        gitLabProject(Feature.ISSUES, FeatureAccess.ENABLED, NOW.plusSeconds(1));
        assertThat(access.features(WORKSPACE, 2)).isEmpty();
    }

    private void gitLabProject(Feature selected, @Nullable FeatureAccess level, Instant at) {
        when(repositories.findMonitoredRepositories(WORKSPACE))
                .thenReturn(List.of(new Stored(
                        5,
                        50,
                        7,
                        42,
                        7,
                        "owner/repo",
                        null,
                        true,
                        false,
                        NOW,
                        selected == Feature.ISSUES ? level : FeatureAccess.ENABLED,
                        selected == Feature.CHANGES ? level : FeatureAccess.ENABLED,
                        selected == Feature.FILES ? level : FeatureAccess.ENABLED,
                        at)));
    }

    private static IdentityView link(long providerId, String providerUserKey) {
        return new IdentityView(providerId * 10, providerId, providerUserKey, "");
    }
}
