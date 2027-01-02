package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery.AccountSummary;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionControllerTest.FakeStrategy;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class ConnectionCatalogTest extends BaseUnitTest {
    @Test
    void shouldRequireTheAuthorizedRootAndExactInstallationAddressForManagement() {
        var config = new GitHubAppConfig(70L, "https://code.example:8443");
        var url = "https://code.example:8443/organizations/atlas/settings/installations/70";
        var tool = (ProviderReference.Visible) ConnectionSummaryDTO.adminReference(
                1, config, null, ConnectionState.ACTIVE, 42, AccountType.ORG, "atlas", url);
        var place = (ProviderReference.VisiblePlace) Objects.requireNonNull(tool.place());
        assertThat(place.id()).isEqualTo("42");
        assertThat(place.path()).isEqualTo("atlas");
        assertThat(tool.url()).isEqualTo(url);
        for (String invalid : List.of(
                url + "?token=x",
                url + "0",
                url.replace("atlas", "other"),
                url.replace(":8443", ""),
                url.replace("code.example", "else.example"))) {
            assertThat(config.managementUrl(AccountType.ORG, "atlas", invalid)).isNull();
        }
        assertThat(config.managementUrl(AccountType.ORG, "atlas", null)).isNull();
        var hidden =
                (ProviderReference.Visible) ConnectionSummaryDTO.reference(1, config, null, ConnectionState.ACTIVE);
        assertThat(hidden.place()).isNull();
        assertThat(hidden.url()).isNull();
        var removed = (ProviderReference.Visible) ConnectionSummaryDTO.adminReference(
                1, config, null, ConnectionState.DISCONNECTED, 42, AccountType.ORG, "atlas", url);
        assertThat(removed.place()).isNull();
        assertThat(removed.url()).isNull();
    }

    @Test
    void shouldWithholdAnotherRootEvenWhenTheAdminSeesTheConnection() {
        var config = new GitLabConfig("https://code.example", 44L, null);
        var tool = (ProviderReference.Visible) ConnectionSummaryDTO.adminReference(
                1, config, null, ConnectionState.ACTIVE, 44, AccountType.ORG, "atlas/sub", null);
        assertThat(((ProviderReference.VisiblePlace) Objects.requireNonNull(tool.place())).path())
                .isEqualTo("atlas/sub");
        var other = (ProviderReference.Visible) ConnectionSummaryDTO.adminReference(
                1, config, null, ConnectionState.ACTIVE, 45, AccountType.ORG, "other/sub", null);
        assertThat(other.place()).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(other.url()).isNull();
    }

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private IntegrationCatalog tools;

    @Mock
    private ConnectableKinds connectable;

    @Mock
    private ConnectionErasures erasures;

    @Mock
    private ConnectedRepositories repositories;

    @Mock
    private EndingTokens endingTokens;

    @Mock
    private ConnectionProgress progress;

    @Mock
    private MemberConnections memberConnections;

    @Mock
    private WorkspaceApps apps;

    @Mock
    private AccountSummaryQuery accounts;

    @InjectMocks
    private ConnectionCatalog catalog;

    @Test
    void shouldResumeTheSameConnectionWhenItsAppIsAvailableAgain() {
        var row = active(IntegrationKind.FIGMA, false);
        var app = Objects.requireNonNull(row.config().oauthAppId());
        offer(IntegrationKind.FIGMA);
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.FIGMA));
        when(connectionRepository.findSummaryRows(eq(7L), anyCollection())).thenReturn(List.of(row));
        when(apps.available(7L, app)).thenReturn(false, false, true, true);

        var paused = catalog.catalog(7L).getFirst();
        assertThat(paused.noActionReason()).isEqualTo(IntegrationNoActionReason.APP_UNAVAILABLE);
        assertThat(paused.nextAction()).isEqualTo(IntegrationNextAction.NONE);
        assertThat(paused.disconnectEffects()).isNotNull();
        assertThat(catalog.read(7L, row.id()).noActionReason()).isEqualTo(IntegrationNoActionReason.APP_UNAVAILABLE);
        assertThat(catalog.catalog(7L).getFirst().nextAction()).isEqualTo(IntegrationNextAction.SYNC);
        assertThat(catalog.read(7L, row.id()).noActionReason()).isNull();
    }

    @Test
    void shouldSayWhoPausedTheConnectionAndOfferNoSync() {
        var row = paused(active(IntegrationKind.GITHUB, false), 5L);
        when(connectionRepository.findSummaryRows(eq(7L), anyCollection())).thenReturn(List.of(row));
        when(accounts.findAllByIds(Set.of(5L)))
                .thenReturn(Map.of(5L, new AccountSummary(5L, "Ada", null)))
                .thenReturn(Map.of());

        var read = catalog.read(7L, row.id());

        assertThat(read.pause()).isEqualTo(new ConnectionPauseDTO(Instant.EPOCH, "Ada"));
        assertThat(read.nextAction()).isEqualTo(IntegrationNextAction.NONE);
        assertThat(read.noActionReason()).isEqualTo(IntegrationNoActionReason.PAUSED);
        assertThat(catalog.read(7L, row.id()).pause()).isEqualTo(new ConnectionPauseDTO(Instant.EPOCH, null));
    }

    private static SummaryRow paused(SummaryRow row, long admin) {
        return new SummaryRow(
                row.id(),
                row.kind(),
                row.state(),
                row.displayName(),
                row.createdAt(),
                row.updatedAt(),
                row.config(),
                row.credentialPresent(),
                row.rotationFailedAt(),
                row.reported(),
                row.eraseAfter(),
                row.lifecycleGeneration(),
                row.root(),
                Instant.EPOCH,
                admin);
    }

    @BeforeEach
    void declareTheTools() {
        lenient()
                .when(tools.severalConnections(any()))
                .thenAnswer(call -> call.<IntegrationKind>getArgument(0).family() == IntegrationFamily.SCM
                        || IntegrationKind.OUTLINE.equals(call.getArgument(0)));
        lenient()
                .when(tools.storesDataByConnection(any()))
                .thenAnswer(call -> !IntegrationKind.SLACK.equals(call.getArgument(0)));
    }

    @Test
    void shouldNotReadAConnectionThatTheWorkspaceDoesNotHave() {
        when(connectionRepository.findSummaryRows(eq(7L), anyCollection()))
                .thenReturn(List.of(active(IntegrationKind.GITHUB, false)));

        assertThatThrownBy(() -> catalog.read(7L, 42L)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void catalogOffersEachSourceBesideActiveAndDisconnectedConnections() {
        when(tools.connectableKinds())
                .thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.SLACK));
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
                Map.of(ConnectionProblemType.CREDENTIAL_REFUSED, new ReportedProblem(Instant.EPOCH, 1, Set.of(), true)),
                null,
                4L,
                null,
                null,
                null);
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
                2L,
                null,
                null,
                null);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(removed, live));

        offer(IntegrationKind.GITHUB, IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .extracting(
                        IntegrationCatalogEntryDTO::kind,
                        IntegrationCatalogEntryDTO::connectionId,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(
                        tuple(IntegrationKind.GITHUB, 13L, IntegrationNextAction.RECONNECT, null),
                        tuple(
                                IntegrationKind.GITHUB,
                                12L,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.PROBLEM),
                        tuple(IntegrationKind.GITHUB, null, IntegrationNextAction.CONNECT, null),
                        tuple(IntegrationKind.GITLAB, null, IntegrationNextAction.CONNECT, null),
                        tuple(
                                IntegrationKind.SLACK,
                                null,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.NOT_ENABLED));
    }

    @Test
    void catalogShowsWhenTheDataOfARemovedConnectionIsErased() {
        var eraseAfter = Instant.EPOCH.plusSeconds(7);
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(removed(8, IntegrationKind.SLACK, eraseAfter)));

        offer(IntegrationKind.SLACK);
        assertThat(catalog.catalog(1L))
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
                        new DisconnectEffectsDTO(List.of(Erased.PRACTICE_CHECKS), List.of(Kept.WORKSPACE), List.of()));
    }

    /**
     * The workspace connected team A, then team B, then A again on its first row, and Slack removed A. B is the newer row,
     * but only A has data that an admin can still keep or erase.
     */
    @Test
    void catalogShowsTheConnectionThatWaitsForItsErasureBeforeALaterOneWithoutData() {
        var eraseAfter = Instant.EPOCH.plusSeconds(7);
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        var teamA = removed(8, IntegrationKind.SLACK, eraseAfter, 4L);
        var teamB = removed(9, IntegrationKind.SLACK, null, 2L);

        offer(IntegrationKind.SLACK);
        for (var rows : List.of(List.of(teamA, teamB), List.of(teamB, teamA))) {
            when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(rows);
            assertThat(catalog.catalog(1L))
                    .singleElement()
                    .extracting(
                            IntegrationCatalogEntryDTO::connectionId,
                            IntegrationCatalogEntryDTO::connectionEtag,
                            IntegrationCatalogEntryDTO::eraseAfter)
                    .containsExactly(8L, "\"4\"", eraseAfter);
        }
    }

    /** Every import names its connection, so a due erasure holds up only the account that it erases. */
    @Test
    void shouldHoldUpOnlyTheEndedAccountWhenASourceErasureIsDue() {
        var due = Instant.EPOCH.plusSeconds(7);
        when(erasures.isDue(any())).thenAnswer(call -> due.equals(call.getArgument(0)));
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(removed(8, IntegrationKind.GITLAB, due), removed(9, IntegrationKind.GITLAB, null)));

        offer(IntegrationKind.GITHUB, IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .extracting(
                        IntegrationCatalogEntryDTO::kind,
                        IntegrationCatalogEntryDTO::connectionId,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(
                        tuple(IntegrationKind.GITHUB, null, IntegrationNextAction.CONNECT, null),
                        tuple(
                                IntegrationKind.GITLAB,
                                8L,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.ERASING),
                        tuple(IntegrationKind.GITLAB, 9L, IntegrationNextAction.RECONNECT, null),
                        tuple(IntegrationKind.GITLAB, null, IntegrationNextAction.CONNECT, null));
    }

    /** The rows of Slack name only the workspace, so another team waits. Those of Outline name their connection. */
    @Test
    void shouldHoldUpTheWholeToolOnlyWhenItsDataNamesNoConnection() {
        var due = Instant.EPOCH.plusSeconds(7);
        when(erasures.isDue(any())).thenAnswer(call -> due.equals(call.getArgument(0)));
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.OUTLINE, IntegrationKind.SLACK));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(removed(8, IntegrationKind.OUTLINE, due), removed(9, IntegrationKind.SLACK, due)));

        offer(IntegrationKind.OUTLINE, IntegrationKind.SLACK);
        assertThat(catalog.catalog(1L))
                .extracting(
                        IntegrationCatalogEntryDTO::kind,
                        IntegrationCatalogEntryDTO::connectionId,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::noActionReason)
                .containsExactlyInAnyOrder(
                        tuple(
                                IntegrationKind.OUTLINE,
                                8L,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.ERASING),
                        tuple(IntegrationKind.OUTLINE, null, IntegrationNextAction.CONNECT, null),
                        tuple(
                                IntegrationKind.SLACK,
                                9L,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.ERASING));
        assertThat(catalog.listForWorkspace(1L))
                .extracting(ConnectionDetailDTO::id, ConnectionDetailDTO::noActionReason)
                .contains(tuple(8L, IntegrationNoActionReason.ERASING));
    }

    @Test
    void catalogKeepsTheActionsOfALiveConnectionBesideDataThatWaitsForItsErasure() {
        var due = Instant.EPOCH.plusSeconds(7);
        lenient().when(erasures.isDue(due)).thenReturn(true);
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.GITLAB, due), row(IntegrationKind.GITLAB, ConnectionState.ACTIVE)));

        offer(IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::nextAction, IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(
                        tuple(IntegrationNextAction.NONE, IntegrationNoActionReason.ERASING),
                        tuple(IntegrationNextAction.SYNC, null),
                        tuple(IntegrationNextAction.CONNECT, null));
    }

    @Test
    void shouldCarryTheProgressOfEachLiveConnection() {
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(active(IntegrationKind.GITLAB, false), removed(8, IntegrationKind.GITLAB, null)));
        // Asked for the live connection only.
        when(progress.of(1L, List.of(new ConnectionProgress.Source(12L, "GITLAB", "42"))))
                .thenReturn(Map.of(
                        12L,
                        new ConnectionProgress.Progress(
                                Instant.EPOCH,
                                new ConnectionProgress.Included(9, 1, 2, 3),
                                new ConnectionProgress.ActiveJob(
                                        5,
                                        ConnectionProgress.Work.RECONCILIATION,
                                        true,
                                        Instant.EPOCH,
                                        4,
                                        null,
                                        "Reads issues"))));

        offer(IntegrationKind.GITLAB);
        assertThat(catalog.listForWorkspace(1L))
                .extracting(ConnectionDetailDTO::id, ConnectionDetailDTO::progress)
                .containsExactly(
                        tuple(
                                12L,
                                new ConnectionProgressDTO(
                                        Instant.EPOCH,
                                        new ConnectionProgressDTO.IncludedProgressDTO(9L, 1L, 2L, 3L),
                                        new ConnectionProgressDTO.ActiveSyncDTO(
                                                5L,
                                                ConnectionProgress.Work.RECONCILIATION,
                                                ConnectionProgressDTO.ActiveSyncDTO.Status.RUNNING,
                                                Instant.EPOCH,
                                                4,
                                                null,
                                                "Reads issues"))),
                        tuple(8L, null));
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
                lifecycleGeneration,
                null,
                null,
                null);
    }

    @Test
    void disabledGitLabKeepsTheRemovedGroupVisibleWithoutOfferingReconnect() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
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
                2L,
                null,
                null,
                null);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(removed));

        run(IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .containsExactly(new IntegrationCatalogEntryDTO(
                        IntegrationKind.GITLAB,
                        "GitLab",
                        null,
                        true,
                        IntegrationNextAction.NONE,
                        IntegrationNoActionReason.NOT_ENABLED,
                        8L,
                        ConnectionState.DISCONNECTED,
                        false,
                        false,
                        null,
                        null,
                        null,
                        "\"2\"",
                        ConnectionSummaryDTO.reference(
                                8L, config(IntegrationKind.GITLAB, false), null, ConnectionState.DISCONNECTED)));
    }

    @Test
    void catalogKeepsEachRemovedInstallationForRepairAndAllowsAnotherScm() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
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
                2L,
                null,
                null,
                null);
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
                6L,
                null,
                null,
                null);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(older, latest));

        offer(IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::connectionId, IntegrationCatalogEntryDTO::nextAction)
                .containsExactly(
                        tuple(older.id(), IntegrationNextAction.NONE),
                        tuple(9L, IntegrationNextAction.NONE),
                        tuple(null, IntegrationNextAction.CONNECT));
    }

    @Test
    void catalogNamesNothingToDoAtTheProviderForAnAppInstallation() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(active(IntegrationKind.GITHUB, true)));

        offer(IntegrationKind.GITHUB);
        assertThat(catalog.catalog(1L))
                .filteredOn(entry -> entry.connectionId() != null)
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.managedAtProvider()).isTrue();
                    assertThat(entry.credentialsStored()).isFalse();
                    assertThat(entry.disconnectEffects())
                            .isEqualTo(new DisconnectEffectsDTO(
                                    List.of(Erased.PRACTICE_CHECKS), List.of(Kept.WORKSPACE), List.of()));
                });
    }

    @Test
    void catalogLeavesNoStepAtTheProviderWhenTheDisconnectAlsoRevokesTheToken() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        var row = active(IntegrationKind.GITLAB, false);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(row));
        when(endingTokens.endsWith(1L, row.id(), row.kind(), row.config())).thenReturn(true);
        offer(IntegrationKind.GITLAB);

        assertThat(catalog.catalog(1L))
                .filteredOn(entry -> entry.connectionId() != null)
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.disconnectEffects())
                            .isEqualTo(new DisconnectEffectsDTO(
                                    List.of(Erased.PRACTICE_CHECKS), List.of(Kept.WORKSPACE), List.of()));
                    assertThat(entry.connectionEtag()).isEqualTo("\"3-token-ends\"");
                });
    }

    /** A tool that is turned off has no sync runner and no strategy, so the server refuses the sync and the disconnect. */
    @Test
    void catalogOffersNothingForAnActiveConnectionThatIsTurnedOff() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        row(IntegrationKind.SLACK, ConnectionState.ACTIVE, ConnectionProblemType.CREDENTIAL_REFUSED)));

        assertThat(catalog.catalog(1L))
                .filteredOn(entry -> entry.connectionId() != null)
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.nextAction()).isEqualTo(IntegrationNextAction.NONE);
                    assertThat(entry.noActionReason()).isEqualTo(IntegrationNoActionReason.NOT_ENABLED);
                    assertThat(entry.problem())
                            .isNotNull()
                            .extracting(ConnectionProblemDTO::repair)
                            .isEqualTo("The connection can be repaired after Slack is enabled on this instance.");
                    assertThat(entry.disconnectEffects()).isNull();
                });
    }

    @Test
    void catalogOffersTheSyncOfASourceThatNoAdminCanConnectAnyMore() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(active(IntegrationKind.GITHUB, false)));

        run(IntegrationKind.GITHUB);
        assertThat(catalog.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::nextAction, IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(tuple(IntegrationNextAction.SYNC, null));
    }

    @Test
    void catalogOffersToConnectAnIntegrationThatTheInstanceOffers() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of());

        offer(IntegrationKind.SLACK);
        assertThat(catalog.catalog(1L))
                .extracting(IntegrationCatalogEntryDTO::nextAction, IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(tuple(IntegrationNextAction.CONNECT, null));
    }

    @Test
    void catalogOffersToReconnectASourceThatNoNewWorkspaceCanUse() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        row(IntegrationKind.GITHUB, ConnectionState.DISCONNECTED),
                        row(IntegrationKind.GITLAB, ConnectionState.DISCONNECTED)));
        when(connectable.reconnects(IntegrationKind.GITHUB, false)).thenReturn(true);

        assertThat(catalog.catalog(1L))
                .extracting(
                        IntegrationCatalogEntryDTO::kind,
                        IntegrationCatalogEntryDTO::nextAction,
                        IntegrationCatalogEntryDTO::noActionReason)
                .containsExactly(
                        tuple(IntegrationKind.GITHUB, IntegrationNextAction.RECONNECT, null),
                        tuple(
                                IntegrationKind.GITLAB,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.NOT_ENABLED));
    }

    @ParameterizedTest
    @EnumSource(ConnectionProblemType.class)
    void shouldRenderEveryActionOfferedForTheProblem(ConnectionProblemType cause) {
        for (var tool : IntegrationKind.linked().toList()) {
            var action = ConnectionFixtures.actionOf(cause, config(tool, false));
            assertThat(action.repair(tool, cause))
                    .as("%s %s", tool, action)
                    .isNotBlank()
                    .doesNotContain("{0}", "%1$s", "%s");
        }
        var appAction = ConnectionFixtures.actionOf(cause, config(IntegrationKind.GITHUB, true));
        assertThat(appAction.repair(IntegrationKind.GITHUB, cause)).isNotBlank().doesNotContain("{0}", "%1$s", "%s");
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
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(row(IntegrationKind.GITLAB, ConnectionState.ACTIVE, problems)));
        offer(IntegrationKind.GITLAB);
        return catalog.catalog(1L).getFirst().nextAction();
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
                        .collect(Collectors.toMap(
                                Function.identity(), type -> new ReportedProblem(Instant.EPOCH, 1, Set.of(), true))),
                null,
                3L,
                null,
                null,
                null);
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
                3L,
                null,
                null,
                null);
    }

    /** This instance offers these integrations. */
    private void offer(IntegrationKind... kinds) {
        lenient().when(connectable.all()).thenReturn(Set.of(kinds));
        for (var kind : kinds) {
            run(kind);
            lenient()
                    .when(connectable.reconnects(eq(kind), anyBoolean()))
                    .thenAnswer(call -> new FakeStrategy(kind).reconnectsSource(call.<Boolean>getArgument(1)));
        }
    }

    /** This instance has the strategy of the integration, also when no admin can connect it now. */
    private void run(IntegrationKind kind) {
        lenient()
                .when(erasures.effects(eq(kind), anyBoolean(), anyBoolean(), anyBoolean()))
                .thenAnswer(call -> Optional.of(new DisconnectEffects(
                        List.of(Erased.PRACTICE_CHECKS),
                        List.of(Kept.WORKSPACE),
                        call.<Boolean>getArgument(1) || call.<Boolean>getArgument(3)
                                ? List.of()
                                : List.copyOf(
                                        new FakeStrategy(kind).stepsAfterDisconnect(call.<Boolean>getArgument(2))))));
    }

    private static ConnectionConfig config(IntegrationKind kind, boolean appInstallation) {
        return switch (kind.name()) {
            case "GITHUB" -> appInstallation ? new GitHubAppConfig(100L, null) : new GitHubPatConfig(null);
            case "GITLAB" -> new GitLabConfig("https://gitlab.com", 42L, null);
            case "SLACK" -> new SlackConfig("T1", "Acme", null);
            case "OUTLINE" -> new OutlineConfig("https://wiki.example.com", null);
            case "FIGMA" -> TestTool.figma("writer");
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
    }

    @Test
    void shouldReportAnUnreadableCredentialOnlyForAConnectionThatUsesOne() {
        offer(IntegrationKind.OUTLINE);
        Instant failed = Instant.EPOCH.plusSeconds(3);
        when(connectionRepository.findSummaryRows(eq(7L), anyCollection()))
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
                                4L,
                                null,
                                null,
                                null),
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
                                Map.of(
                                        ConnectionProblemType.CREDENTIAL_REFUSED,
                                        new ReportedProblem(Instant.EPOCH, 1, Set.of(), true)),
                                null,
                                5L,
                                null,
                                null,
                                null)));

        assertThat(catalog.listForWorkspace(7L))
                .extracting(
                        ConnectionDetailDTO::id,
                        ConnectionDetailDTO::managedAtProvider,
                        ConnectionDetailDTO::credentialsStored,
                        ConnectionDetailDTO::nextAction,
                        ConnectionDetailDTO::problem)
                .containsExactly(
                        tuple(11L, true, false, IntegrationNextAction.SYNC, null),
                        tuple(
                                12L,
                                false,
                                true,
                                IntegrationNextAction.NONE,
                                new ConnectionProblemDTO(
                                        ConnectionProblemType.CREDENTIAL_UNREADABLE,
                                        ConnectionProblemAction.REPLACE_TOKEN,
                                        "Replace the API key.",
                                        failed,
                                        null)));
    }

    @Test
    void shouldGiveEachOfTwoConnectionsItsOwnStateAndAction() {
        var due = Instant.EPOCH.plusSeconds(7);
        lenient().when(erasures.isDue(due)).thenReturn(true);
        when(memberConnections.of(1L)).thenReturn(Set.of(12L));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.GITLAB, due),
                        active(IntegrationKind.GITLAB, false),
                        removed(9, IntegrationKind.GITLAB, null)));

        offer(IntegrationKind.GITLAB);
        assertThat(catalog.listForWorkspace(1L))
                .extracting(
                        ConnectionDetailDTO::id,
                        ConnectionDetailDTO::state,
                        ConnectionDetailDTO::nextAction,
                        ConnectionDetailDTO::noActionReason,
                        ConnectionDetailDTO::membersJoin)
                .containsExactly(
                        tuple(
                                8L,
                                ConnectionState.DISCONNECTED,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.ERASING,
                                null),
                        tuple(12L, ConnectionState.ACTIVE, IntegrationNextAction.SYNC, null, true),
                        tuple(9L, ConnectionState.DISCONNECTED, IntegrationNextAction.RECONNECT, null, null));
        assertThat(catalog.read(1L, 12L)).isEqualTo(catalog.listForWorkspace(1L).get(1));
    }

    @Test
    void shouldOfferNoWayBackToAnEndedConnectionBesideTheOnlyOneOfItsTool() {
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.SLACK, null), row(IntegrationKind.SLACK, ConnectionState.ACTIVE)));

        offer(IntegrationKind.SLACK);
        assertThat(catalog.listForWorkspace(1L).getFirst().noActionReason())
                .isEqualTo(IntegrationNoActionReason.OTHER_CONNECTED);
    }

    /** A project that is no longer monitored has no name, so an empty list is not the same as no list. */
    @Test
    void shouldNameTheProjectsOfAProblemThatTheWorkspaceStillMonitors() {
        when(connectionRepository.findSummaryRows(eq(7L), anyCollection()))
                .thenReturn(List.of(gitLabWithoutWebhooksOf(12L, 41L, 42L), gitLabWithoutWebhooksOf(13L, 41L, 42L)));
        when(repositories.names(7L, 12L, Set.of(41L, 42L))).thenReturn(List.of("team/api"));
        when(repositories.names(7L, 13L, Set.of(41L, 42L))).thenReturn(List.of());

        assertThat(catalog.listForWorkspace(7L))
                .extracting(ConnectionDetailDTO::problem)
                .containsExactly(webhookMissingFor(List.of("team/api")), webhookMissingFor(List.of()));
    }

    private static SummaryRow gitLabWithoutWebhooksOf(long connectionId, Long... projects) {
        return new SummaryRow(
                connectionId,
                IntegrationKind.GITLAB,
                ConnectionState.ACTIVE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                config(IntegrationKind.GITLAB, false),
                true,
                null,
                Map.of(
                        ConnectionProblemType.WEBHOOK_UNAVAILABLE,
                        new ReportedProblem(Instant.EPOCH, 1, Set.of(projects), true)),
                null,
                3L,
                null,
                null,
                null);
    }

    private static ConnectionProblemDTO webhookMissingFor(List<String> projects) {
        return new ConnectionProblemDTO(
                ConnectionProblemType.WEBHOOK_UNAVAILABLE,
                ConnectionProblemAction.GRANT_WEBHOOK_ACCESS,
                "Give the token the Owner role on the group, or the Maintainer role on its projects. If the token"
                        + " already has one of these roles, ask your instance operator to check the server log.",
                Instant.EPOCH,
                projects);
    }
}
