package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionControllerTest.FakeStrategy;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.connections.provider.figma.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAdmins;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Covers the logic that moved out of the controller — workspace-scoped lookup +
 * inline-connection creation. The companion {@link ConnectionControllerTest} mocks
 * this service away to test the HTTP adapter shell in isolation.
 */
class ConnectionAdminServiceTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionLifecycle connectionLifecycle;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private WorkspaceAdmins admins;

    @Mock
    private EntityManager entityManager;

    @Mock
    private IntegrationCatalog.Registered providerNames;

    @Mock
    private ProviderResourceOperations operations;

    @Mock
    private ProviderResourceRegistrations registrations;

    @Mock
    private SourceProviderNamespaces namespaces;

    @Mock
    private ConnectableKinds connectable;

    @Mock
    private ConnectionErasures erasures;

    @Mock
    private ConnectionDataSweeper dataSweeper;

    private CredentialBundleConverter credentialConverter;
    private ConnectionAdminService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // Real converter so the encrypt/round-trip behaviour is exercised end-to-end.
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        service = new ConnectionAdminService(
                connectionRepository,
                connectionLifecycle,
                workspaces,
                admins,
                providerNames,
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter),
                operations,
                registrations,
                namespaces,
                connectable,
                erasures,
                dataSweeper);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
        lenient()
                .when(providerNames.connectableKinds())
                .thenReturn(EnumSet.complementOf(EnumSet.of(IntegrationKind.FIGMA)));
    }

    @Test
    void catalogShowsTheLiveBindingWithItsOwnCredentialAndHidesTheOtherScm() {
        when(providerNames.connectableKinds())
                .thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        var live = new SummaryRow(
                12,
                IntegrationKind.GITHUB,
                ConnectionState.ACTIVE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                config(IntegrationKind.GITHUB, false),
                true,
                null,
                Map.of(ConnectionProblemType.CREDENTIAL_REFUSED, new ReportedProblem(Instant.EPOCH, 1)),
                null,
                4L);
        var removed = new SummaryRow(
                13,
                IntegrationKind.GITHUB,
                ConnectionState.DISCONNECTED,
                null,
                Instant.EPOCH.plusSeconds(1),
                Instant.EPOCH.plusSeconds(1),
                config(IntegrationKind.GITHUB, true),
                false,
                null,
                Map.of(),
                null,
                2L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(removed, live));

        offer(IntegrationKind.GITHUB);
        assertThat(service.catalog(1L))
                .containsExactly(
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITHUB,
                                "GitHub",
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.PROBLEM,
                                12L,
                                ConnectionState.ACTIVE,
                                false,
                                true,
                                new ConnectionProblemDTO(
                                        ConnectionProblemType.CREDENTIAL_REFUSED,
                                        ConnectionProblemAction.REPLACE_TOKEN,
                                        Instant.EPOCH),
                                new DisconnectEffectsDTO(
                                        List.of(Erased.PRACTICE_RESULTS),
                                        List.of(Kept.WORKSPACE),
                                        List.of(ProviderStep.REVOKE_ACCESS_TOKEN)),
                                null,
                                "\"4\""),
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.SLACK,
                                "Slack",
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.NOT_ENABLED,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null,
                                null,
                                null));
    }

    @Test
    void catalogShowsWhenTheDataOfARemovedConnectionIsErased() {
        var eraseAfter = Instant.EPOCH.plusSeconds(7);
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        when(connectionRepository.findSummaryRows(1L))
                .thenReturn(List.of(removed(8, IntegrationKind.SLACK, eraseAfter)));

        offer(IntegrationKind.SLACK);
        assertThat(service.catalog(1L))
                .singleElement()
                .extracting(
                        IntegrationCatalogEntryDTO::connectionId,
                        IntegrationCatalogEntryDTO::eraseAfter,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::disconnectEffects)
                .containsExactly(
                        8L,
                        eraseAfter,
                        IntegrationNextAction.CONNECT,
                        // Slack removed the app itself, so an earlier erasure leaves nothing to do there.
                        new DisconnectEffectsDTO(List.of(Erased.PRACTICE_RESULTS), List.of(Kept.WORKSPACE), List.of()));
    }

    /**
     * The workspace connected team A, then team B, then A again on its first row, and Slack removed A. B is the newer row,
     * but only A has data that an admin can still keep or erase.
     */
    @Test
    void catalogShowsTheConnectionThatWaitsForItsErasureBeforeALaterOneWithoutData() {
        var eraseAfter = Instant.EPOCH.plusSeconds(7);
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        var teamA = removed(8, IntegrationKind.SLACK, eraseAfter, 4L);
        var teamB = removed(9, IntegrationKind.SLACK, null, 2L);

        offer(IntegrationKind.SLACK);
        for (var rows : List.of(List.of(teamA, teamB), List.of(teamB, teamA))) {
            when(connectionRepository.findSummaryRows(1L)).thenReturn(rows);
            assertThat(service.catalog(1L))
                    .singleElement()
                    .extracting(
                            IntegrationCatalogEntryDTO::connectionId,
                            IntegrationCatalogEntryDTO::connectionEtag,
                            IntegrationCatalogEntryDTO::eraseAfter)
                    .containsExactly(8L, "\"4\"", eraseAfter);
        }
    }

    /** The owners erase the data of a whole family, so the other tool of the family waits too. */
    @Test
    void catalogOffersNothingInAFamilyWhileADueErasureIsNotDone() {
        var due = Instant.EPOCH.plusSeconds(7);
        when(erasures.isDue(due)).thenReturn(true);
        when(providerNames.connectableKinds())
                .thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.OUTLINE));
        when(providerNames.displayName(any())).thenReturn("Tool");
        when(connectionRepository.findSummaryRows(1L))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.GITLAB, due),
                        // A later connection of the same tool. Its data is gone.
                        removed(9, IntegrationKind.GITLAB, null)));

        offer(IntegrationKind.GITLAB, IntegrationKind.OUTLINE);
        assertThat(service.catalog(1L))
                .extracting(
                        IntegrationCatalogEntryDTO::kind,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(
                        tuple(IntegrationKind.GITHUB, IntegrationNextAction.NONE, IntegrationNoActionReason.ERASING),
                        tuple(IntegrationKind.GITLAB, IntegrationNextAction.NONE, IntegrationNoActionReason.ERASING),
                        tuple(IntegrationKind.OUTLINE, IntegrationNextAction.CONNECT, null));
    }

    @Test
    void catalogKeepsTheActionsOfALiveConnectionBesideDataThatWaitsForItsErasure() {
        var due = Instant.EPOCH.plusSeconds(7);
        lenient().when(erasures.isDue(due)).thenReturn(true);
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        when(connectionRepository.findSummaryRows(1L))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.GITLAB, due), row(IntegrationKind.GITLAB, ConnectionState.ACTIVE)));

        offer(IntegrationKind.GITLAB);
        assertThat(service.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::nextAction, IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(tuple(IntegrationNextAction.SYNC, null));
    }

    private static SummaryRow removed(long id, IntegrationKind kind, @Nullable Instant eraseAfter) {
        return removed(id, kind, eraseAfter, 2L);
    }

    private static SummaryRow removed(
            long id, IntegrationKind kind, @Nullable Instant eraseAfter, long lifecycleGeneration) {
        return new SummaryRow(
                id,
                kind,
                ConnectionState.DISCONNECTED,
                null,
                Instant.EPOCH.plusSeconds(id),
                Instant.EPOCH.plusSeconds(id),
                config(kind, false),
                false,
                null,
                Map.of(),
                eraseAfter,
                lifecycleGeneration);
    }

    @Test
    void disabledGitLabKeepsTheRemovedGroupVisibleWithoutOfferingReconnect() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        var removed = new SummaryRow(
                8,
                IntegrationKind.GITLAB,
                ConnectionState.DISCONNECTED,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                config(IntegrationKind.GITLAB, false),
                false,
                null,
                Map.of(),
                null,
                2L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(removed));

        run(IntegrationKind.GITLAB);
        assertThat(service.catalog(1L))
                .containsExactly(new IntegrationCatalogEntryDTO(
                        IntegrationKind.GITLAB,
                        "GitLab",
                        IntegrationNextAction.NONE,
                        IntegrationNoActionReason.NOT_ENABLED,
                        8L,
                        ConnectionState.DISCONNECTED,
                        false,
                        false,
                        null,
                        null,
                        null,
                        "\"2\""));
    }

    @Test
    void catalogKeepsTheLastRemovedInstallationForRepairAndAllowsAnotherScm() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        when(providerNames.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        var older = new SummaryRow(
                8,
                IntegrationKind.GITHUB,
                ConnectionState.DISCONNECTED,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                config(IntegrationKind.GITHUB, false),
                true,
                null,
                Map.of(),
                null,
                2L);
        // Older versions could store an installation identity in the credential column.
        var latest = new SummaryRow(
                9,
                IntegrationKind.GITHUB,
                ConnectionState.DISCONNECTED,
                null,
                Instant.EPOCH.plusSeconds(1),
                Instant.EPOCH.plusSeconds(1),
                config(IntegrationKind.GITHUB, true),
                true,
                Instant.EPOCH,
                Map.of(),
                null,
                6L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(older, latest));

        offer(IntegrationKind.GITLAB);
        assertThat(service.catalog(1L))
                .containsExactly(
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITHUB,
                                "GitHub",
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.NOT_ENABLED,
                                9L,
                                ConnectionState.DISCONNECTED,
                                true,
                                false,
                                null,
                                null,
                                null,
                                "\"6\""),
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITLAB,
                                "GitLab",
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.CHOSEN_WITH_WORKSPACE,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null,
                                null,
                                null));
    }

    @Test
    void catalogNamesNothingToDoAtTheProviderForAnAppInstallation() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB));
        when(providerNames.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(active(IntegrationKind.GITHUB, true)));

        offer(IntegrationKind.GITHUB);
        assertThat(service.catalog(1L))
                .singleElement()
                .extracting(IntegrationCatalogEntryDTO::disconnectEffects)
                .isEqualTo(
                        new DisconnectEffectsDTO(List.of(Erased.PRACTICE_RESULTS), List.of(Kept.WORKSPACE), List.of()));
    }

    /** A tool that is turned off has no sync runner and no strategy, so the server refuses the sync and the disconnect. */
    @Test
    void catalogOffersNothingForAnActiveConnectionThatIsTurnedOff() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(active(IntegrationKind.SLACK, false)));

        assertThat(service.catalog(1L)).singleElement().satisfies(entry -> {
            assertThat(entry.nextAction()).isEqualTo(IntegrationNextAction.NONE);
            assertThat(entry.noActionReason()).isEqualTo(IntegrationNoActionReason.NOT_ENABLED);
            assertThat(entry.disconnectEffects()).isNull();
        });
    }

    @Test
    void catalogOffersTheSyncOfASourceThatNoAdminCanConnectAnyMore() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB));
        when(providerNames.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(active(IntegrationKind.GITHUB, false)));

        run(IntegrationKind.GITHUB);
        assertThat(service.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::nextAction, IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(tuple(IntegrationNextAction.SYNC, null));
    }

    @Test
    void catalogOffersToConnectAnIntegrationThatTheInstanceOffers() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of());

        offer(IntegrationKind.SLACK);
        assertThat(service.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::nextAction, IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(tuple(IntegrationNextAction.CONNECT, null));
    }

    @Test
    void catalogOffersToReconnectOnlyASourceThatConnectsToTheSamePlaceAgain() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        when(connectionRepository.findSummaryRows(1L))
                .thenReturn(List.of(
                        row(IntegrationKind.GITHUB, ConnectionState.DISCONNECTED),
                        row(IntegrationKind.GITLAB, ConnectionState.DISCONNECTED)));
        when(providerNames.displayName(any())).thenReturn("Source control");

        offer(IntegrationKind.GITHUB, IntegrationKind.GITLAB);
        assertThat(service.catalog(1L))
                .extracting(
                        IntegrationCatalogEntryDTO::kind,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(
                        tuple(
                                IntegrationKind.GITHUB,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.CHOSEN_WITH_WORKSPACE),
                        tuple(IntegrationKind.GITLAB, IntegrationNextAction.RECONNECT, null));
    }

    @ParameterizedTest
    @EnumSource(ConnectionProblemType.class)
    void catalogOffersNoSyncOnlyWhileAProblemStopsIt(ConnectionProblemType type) {
        boolean stopped = Set.of(
                        ConnectionProblemType.CREDENTIAL_UNREADABLE,
                        ConnectionProblemType.PROVIDER_SUSPENDED,
                        ConnectionProblemType.CREDENTIAL_REFUSED)
                .contains(type);

        assertThat(gitLabNextActionWith(type))
                .isEqualTo(stopped ? IntegrationNextAction.NONE : IntegrationNextAction.SYNC);
    }

    @Test
    void catalogOffersNoSyncWhileOneOfSeveralProblemsStopsIt() {
        assertThat(gitLabNextActionWith(
                        ConnectionProblemType.WEBHOOK_UNAVAILABLE, ConnectionProblemType.CREDENTIAL_REFUSED))
                .isEqualTo(IntegrationNextAction.NONE);
        assertThat(gitLabNextActionWith(
                        ConnectionProblemType.WEBHOOK_UNAVAILABLE, ConnectionProblemType.CREDENTIAL_EXPIRING))
                .isEqualTo(IntegrationNextAction.SYNC);
    }

    private IntegrationNextAction gitLabNextActionWith(ConnectionProblemType... problems) {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        when(connectionRepository.findSummaryRows(1L))
                .thenReturn(List.of(row(IntegrationKind.GITLAB, ConnectionState.ACTIVE, problems)));
        offer(IntegrationKind.GITLAB);
        return service.catalog(1L).getFirst().nextAction();
    }

    /** The unreadable credential has its own column, so it is not one of the reported problems. */
    private static SummaryRow row(IntegrationKind kind, ConnectionState state, ConnectionProblemType... problems) {
        var types = Set.of(problems);
        return new SummaryRow(
                12,
                kind,
                state,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                config(kind, false),
                true,
                types.contains(ConnectionProblemType.CREDENTIAL_UNREADABLE) ? Instant.EPOCH : null,
                types.stream()
                        .filter(type -> type != ConnectionProblemType.CREDENTIAL_UNREADABLE)
                        .collect(Collectors.toMap(Function.identity(), type -> new ReportedProblem(Instant.EPOCH, 1))),
                null,
                3L);
    }

    private static SummaryRow active(IntegrationKind kind, boolean appInstallation) {
        return new SummaryRow(
                12,
                kind,
                ConnectionState.ACTIVE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                config(kind, appInstallation),
                !appInstallation,
                null,
                Map.of(),
                null,
                3L);
    }

    /** This instance offers these integrations. */
    private void offer(IntegrationKind... kinds) {
        lenient().when(connectable.all()).thenReturn(Set.of(kinds));
        for (var kind : kinds) {
            run(kind);
            lenient().when(connectable.reconnects(kind)).thenReturn(new FakeStrategy(kind).reconnectsSource());
        }
    }

    /** This instance has the strategy of the integration, also when no admin can connect it now. */
    private void run(IntegrationKind kind) {
        lenient()
                .when(erasures.effects(eq(kind), anyBoolean(), anyBoolean()))
                .thenAnswer(call -> Optional.of(new DisconnectEffects(
                        List.of(Erased.PRACTICE_RESULTS),
                        List.of(Kept.WORKSPACE),
                        call.<Boolean>getArgument(1)
                                ? List.of()
                                : List.copyOf(
                                        new FakeStrategy(kind).stepsAfterDisconnect(call.<Boolean>getArgument(2))))));
    }

    private static ConnectionConfig config(IntegrationKind kind, boolean appInstallation) {
        return switch (kind) {
            case GITHUB -> appInstallation ? new GitHubAppConfig(100L, null) : new GitHubPatConfig(null);
            case GITLAB -> new GitLabConfig("https://gitlab.com", 42L, null);
            case SLACK -> new SlackConfig("T1", "Acme", null);
            case OUTLINE -> new OutlineConfig("https://wiki.example.com", null);
            case FIGMA -> new FigmaConfig(null);
        };
    }

    @Test
    void shouldReportAnUnreadableCredentialOnlyForAConnectionThatUsesOne() {
        Instant failed = Instant.EPOCH.plusSeconds(3);
        when(connectionRepository.findSummaryRows(7L))
                .thenReturn(List.of(
                        new SummaryRow(
                                11,
                                IntegrationKind.GITHUB,
                                ConnectionState.ACTIVE,
                                "acme",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(1),
                                config(IntegrationKind.GITHUB, true),
                                true,
                                failed,
                                Map.of(),
                                null,
                                4L),
                        new SummaryRow(
                                12,
                                IntegrationKind.OUTLINE,
                                ConnectionState.ACTIVE,
                                null,
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(2),
                                config(IntegrationKind.OUTLINE, false),
                                true,
                                failed,
                                Map.of(ConnectionProblemType.CREDENTIAL_REFUSED, new ReportedProblem(Instant.EPOCH, 1)),
                                null,
                                5L)));

        assertThat(service.listForWorkspace(7L))
                .containsExactly(
                        new ConnectionSummaryDTO(
                                11L,
                                IntegrationKind.GITHUB,
                                IntegrationFamily.SCM,
                                ConnectionState.ACTIVE,
                                "acme",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(1),
                                null,
                                null,
                                "\"4\""),
                        new ConnectionSummaryDTO(
                                12L,
                                IntegrationKind.OUTLINE,
                                IntegrationKind.OUTLINE.family(),
                                ConnectionState.ACTIVE,
                                null,
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(2),
                                new ConnectionProblemDTO(
                                        ConnectionProblemType.CREDENTIAL_UNREADABLE,
                                        ConnectionProblemAction.REPLACE_TOKEN,
                                        failed),
                                null,
                                "\"5\""));
    }

    /** The lifecycle asks for admission under the lock of the workspace, which each role change takes first. */
    @Test
    void shouldEraseNothingWhenTheAdminLostTheRoleBeforeTheLock() {
        var connection =
                new Connection(42L, IntegrationKind.OUTLINE, new OutlineConfig("https://wiki.example.com", "team-1"));
        ReflectionTestUtils.setField(connection, "id", 7L);
        when(connectionLifecycle.disconnect(any(), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<Connection>>getArgument(3).accept(connection);
            return true;
        });
        var lostRole = new AccessForbiddenException("no longer an admin");
        doThrow(lostRole).when(admins).require(42L, 9L);

        assertThatThrownBy(() -> service.disconnect(
                        connection, 9L, ConnectionLifecycle.Cause.credentialReplaced(7L, 9L), null, locked -> {}))
                .isSameAs(lostRole);
        verifyNoInteractions(dataSweeper);
    }

    @Test
    void shouldReadAConnectionOnlyTogetherWithItsWorkspace() {
        Connection connection = new Connection(7L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        when(connectionRepository.findByIdAndWorkspaceId(42L, 7L)).thenReturn(Optional.of(connection));

        assertThat(service.findInWorkspaceOrThrow(7L, 42L)).isSameAs(connection);
        assertThatThrownBy(() -> service.findInWorkspaceOrThrow(999L, 42L)).isInstanceOf(NoSuchElementException.class);

        verify(connectionRepository, never()).findById(any());
    }

    @Test
    void createInlineConnection_happyPath() {
        long workspaceId = 17L;
        when(workspaces.findStateForUpdate(workspaceId))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(workspaceId, "test", "ACTIVE", true)));
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> {
            Connection saved = inv.getArgument(0);
            setId(saved, 99L);
            return saved;
        });
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectInitiation.Inline.class), any()))
                .thenAnswer(inv -> {
                    Connection conn = inv.getArgument(0);
                    ConnectionFixtures.reachState(conn, ConnectionState.ACTIVE);
                    return conn;
                });

        var checked = new ConnectInitiation.Install(
                new BearerToken("ol-test", null), new OutlineConfig("https://wiki.example.com", "200"));
        var inline = service.createInlineConnection(workspaceId, IntegrationKind.OUTLINE, checked, 42L);

        assertThat(inline.created()).isTrue();
        Connection result = inline.connection();
        assertThat(result.getId()).isEqualTo(99L);
        assertThat(result.getKind()).isEqualTo(IntegrationKind.OUTLINE);
        assertThat(result.getProviderAccountId()).isEqualTo("200");
        assertThat(result.getConfig())
                .isInstanceOfSatisfying(
                        OutlineConfig.class, cfg -> assertThat(cfg.serverUrl()).isEqualTo("https://wiki.example.com"));
        assertThat(result.getCredentialsAlg()).isEqualTo(CredentialBundleConverter.ALGORITHM_TAG);
        assertThat(result.getCredentialsEncrypted()).isNotNull();
        // Round-trip the freshly-encrypted blob to prove it's not a placeholder.
        assertThat(CredentialReaders.forTests(credentialConverter).credentialsOf(result))
                .contains(new BearerToken("ol-test", null));
        verify(connectionLifecycle).connect(result, checked, 42L);
    }

    @Test
    void createInlineConnection_missingWorkspace_throws() {
        when(workspaces.findStateForUpdate(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createInlineConnection(
                        99L,
                        IntegrationKind.OUTLINE,
                        new ConnectInitiation.Install(
                                new BearerToken("t", null), new OutlineConfig("https://wiki.example.com", "x")),
                        42L))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseAWorkspaceCredentialForAReaderOnlyIntegration() {
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        var install = new ConnectInitiation.Install(new BearerToken("token", null), new FigmaConfig(null));

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.FIGMA, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, operations, registrations, connectionLifecycle);
    }

    @Test
    void shouldRejectAnInstallThatWouldSkipTheSourceReconnectLock() {
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        String origin = "https://gitlab.example.test";
        var install =
                new ConnectInitiation.Install(new BearerToken("fresh", null), new GitLabConfig(origin, 42L, null));

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, operations, registrations, connectionLifecycle);
    }

    @Test
    void shouldLeaveTheCredentialUntouchedWhenTheConnectionChangesBeforeTheLock() {
        String origin = "https://gitlab.example.test";
        var config = new GitLabConfig(origin, 42L, null);
        var workspace = new Workspace();
        workspace.setId(17L);
        var previous = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);
        setId(previous, 99L);
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long generation = previous.getCredentialsGeneration();
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        when(connectionRepository.findByWorkspaceId(17L)).thenReturn(List.of(previous));
        when(connectionRepository.findByIdAndWorkspaceId(99L, 17L)).thenReturn(Optional.of(previous));
        doAnswer(call -> {
                    ReflectionTestUtils.setField(previous, "version", 1L);
                    return null;
                })
                .when(entityManager)
                .refresh(previous);
        var token = new BearerToken("fresh", null);
        var reconnect = new ConnectInitiation.ReconnectSource(token, 99L, "group");

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, reconnect, 42L))
                .isInstanceOf(TransientDataAccessResourceException.class);

        var order = inOrder(namespaces, workspaces, admins, operations, connectionRepository, entityManager);
        // The copy fence comes before the workspace row (ProviderSyncLocks).
        order.verify(namespaces).holdBeforeConnection();
        order.verify(workspaces).findStateForUpdate(17L);
        // The role is asked under the workspace row, which each role change locks first.
        order.verify(admins).require(17L, 42L);
        order.verify(operations).requireAdoptableChange(previous, config, token);
        order.verify(connectionRepository).acquireLifecycleLock(99L, 17L);
        order.verify(entityManager).refresh(previous);
        assertThat(previous.getCredentialsGeneration()).isEqualTo(generation);
        verifyNoInteractions(registrations, connectionLifecycle);
    }

    private static void setId(Connection c, long id) {
        ReflectionTestUtils.setField(c, "id", id);
    }
}
