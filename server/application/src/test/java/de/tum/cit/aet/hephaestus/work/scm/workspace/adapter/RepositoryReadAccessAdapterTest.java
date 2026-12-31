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
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository.FeatureLevels;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositories;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositoryAccess.AvailableMonitor;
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
    private ToolRepositories repositories;

    @Mock
    private ToolRepositoryAccess confirmations;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private IdentityProviderLookup providers;

    private RepositoryReadAccessAdapter access;

    private static final FeatureLevels WHOLE = new FeatureLevels(Set.of(), Set.of(), null);

    private enum Visibility {
        PUBLIC,
        INTERNAL,
        PRIVATE
    }

    /** Who reads one feature of a GitLab project. */
    private enum Level {
        EVERYONE,
        MEMBERS,
        NOBODY
    }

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
                new RepositoryMonitors(List.of(repositories)),
                List.of(confirmations),
                visibility,
                identities,
                providers,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void monitored(Row... rows) {
        when(repositories.repositories(WORKSPACE))
                .thenReturn(Arrays.stream(rows)
                        .map(RepositoryReadAccessAdapterTest::stored)
                        .toList());
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(Arrays.stream(rows)
                        .map(row -> new AvailableMonitor(
                                row.id() * 10, row.id() * 100, row.isPublic(), 7L, 1L, NOW, NOW, false))
                        .toList());
    }

    private static MonitoredRepository stored(Row row) {
        return new MonitoredRepository(
                row.id() * 10,
                7L,
                row.id(),
                row.id() * 100,
                row.providerId(),
                "owner/repo-" + row.id(),
                null,
                row.isPublic(),
                row.visibility() == Visibility.PRIVATE,
                row.readersListedAt(),
                WHOLE);
    }

    /** A public repository with the number 42 at its provider. */
    private static MonitoredRepository everyoneReads(long id, long monitorId, long connectionId, long providerId) {
        return new MonitoredRepository(
                monitorId, connectionId, id, 42, providerId, "lab/api", null, true, false, null, WHOLE);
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
        when(confirmations.readByEveryCollaborator(
                        List.of(5L, 6L), 7L, IdentityProviderType.GITLAB, Set.of(101L, 102L)))
                .thenReturn(Set.of(5L));

        assertThat(access.confirmedForAll(WORKSPACE, List.of(5L, 6L, 8L), () -> List.of(1L, 2L)))
                .containsExactly(5L);
        verify(confirmations, never()).readByEveryCollaborator(any(), eq(8L), any(), any());
    }

    @Test
    void shouldNotLendPublicProofToTheSameNumberOnAnotherServer() {
        when(repositories.repositories(WORKSPACE))
                .thenReturn(List.of(
                        everyoneReads(5, 50, 7, 7),
                        everyoneReads(6, 60, 7, 8)));
        when(confirmations.availableMonitors(WORKSPACE))
                .thenReturn(List.of(
                        new AvailableMonitor(50, 42, true, 7L, 1L, NOW, NOW, false),
                        new AvailableMonitor(60, 42, false, 7L, 1L, NOW, NOW, false)));

        assertThat(access.confirmedFor(WORKSPACE, 1L)).containsExactly(5L);
    }

    @Test
    void shouldKeepProofOnTheMonitorThatConfirmedTheRepository() {
        when(repositories.repositories(WORKSPACE))
                .thenReturn(List.of(
                        everyoneReads(5, 50, 7, 7),
                        everyoneReads(5, 60, 8, 7)));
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
        verify(confirmations, never()).readByEveryCollaborator(any(), anyLong(), any(), any());
    }

    /** An account without a link to the provider names no user there, so a listing proves nothing about it. */
    @Test
    void shouldKnowNothingAboutAnAccountWithoutALinkToTheProvider() {
        monitored(new Row(5L, 7L, Visibility.INTERNAL, NOW));
        when(identities.activeLinksForAccounts(Set.of(1L))).thenReturn(Map.of());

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
        when(confirmations.readByEveryCollaborator(List.of(8L), 7L, IdentityProviderType.GITHUB, Set.of(101L)))
                .thenReturn(Set.of(8L));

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
        when(confirmations.readByEveryCollaborator(List.of(5L), 7L, IdentityProviderType.GITLAB, Set.of(101L)))
                .thenReturn(Set.of(5L));

        for (var selected : Feature.values()) {
            var others = EnumSet.complementOf(EnumSet.of(selected));
            var required = Set.of(selected);
            gitLabProject(selected, Level.MEMBERS, NOW);
            assertThat(access.features(WORKSPACE, 1).get(key)).isEqualTo(Feature.ALL);
            assertThat(access.features(WORKSPACE, 2).get(key)).isEqualTo(others);
            assertThat(access.proof(WORKSPACE, 7, 5, 1, required)).isPresent();
            assertThat(access.proof(WORKSPACE, 7, 5, 2, required)).isEmpty();
            assertThat(access.proof(WORKSPACE, 7, 5, 2, others)).isPresent();

            gitLabProject(selected, Level.NOBODY, NOW);
            assertThat(access.features(WORKSPACE, 1).get(key)).isEqualTo(others);
            assertThat(access.features(WORKSPACE, 2).get(key)).isEqualTo(others);
            assertThat(access.proof(WORKSPACE, 7, 5, 1, required)).isEmpty();
            assertThat(access.proof(WORKSPACE, 7, 5, 2, others)).isPresent();
            assertThat(access.confirmedMonitors(WORKSPACE, 7, () -> List.of(2L)))
                    .containsExactly(50L);
            assertThat(access.confirmedForAll(WORKSPACE, List.of(5L), () -> List.of(2L)))
                    .containsExactly(5L);
        }
        gitLabProject(Feature.ISSUES, Level.EVERYONE, NOW.minus(Duration.ofDays(2)));
        assertThat(access.features(WORKSPACE, 1)).isEmpty();
        gitLabProject(Feature.ISSUES, Level.EVERYONE, NOW.plusSeconds(1));
        assertThat(access.features(WORKSPACE, 2)).isEmpty();
    }

    private void gitLabProject(Feature selected, Level level, Instant at) {
        var others = EnumSet.complementOf(EnumSet.of(selected));
        var everyone = EnumSet.copyOf(others);
        if (level == Level.EVERYONE) everyone.add(selected);
        var members = level == Level.MEMBERS ? Set.of(selected) : Set.<Feature>of();
        when(repositories.repositories(WORKSPACE))
                .thenReturn(List.of(new MonitoredRepository(
                        50,
                        7,
                        5,
                        42,
                        7,
                        "owner/repo",
                        null,
                        true,
                        false,
                        NOW,
                        new FeatureLevels(everyone, members, at))));
    }

    private static IdentityView link(long providerId, String providerUserKey) {
        return new IdentityView(providerId * 10, providerId, providerUserKey, "");
    }
}
