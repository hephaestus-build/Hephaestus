package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionControllerTest.FakeStrategy;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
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

    @InjectMocks
    private ConnectionCatalog catalog;

    @Test
    void shouldNotReadAConnectionThatTheWorkspaceDoesNotHave() {
        when(connectionRepository.findByIdAndWorkspaceId(42L, 7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> catalog.read(7L, 42L)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void catalogShowsTheLiveBindingWithItsOwnCredentialAndHidesTheOtherScm() {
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
                null);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(removed, live));

        offer(IntegrationKind.GITHUB);
        assertThat(catalog.catalog(1L))
                .containsExactly(
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITHUB,
                                "GitHub",
                                null,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.PROBLEM,
                                12L,
                                ConnectionState.ACTIVE,
                                false,
                                true,
                                new ConnectionProblemDTO(
                                        ConnectionProblemType.CREDENTIAL_REFUSED,
                                        ConnectionProblemAction.REPLACE_TOKEN,
                                        "Replace the token.",
                                        Instant.EPOCH,
                                        null),
                                new DisconnectEffectsDTO(
                                        List.of(Erased.PRACTICE_RESULTS),
                                        List.of(Kept.WORKSPACE),
                                        List.of(ProviderStep.REVOKE_ACCESS_TOKEN)),
                                null,
                                "\"4\"",
                                ConnectionSummaryDTO.reference(
                                        12L, config(IntegrationKind.GITHUB, false), null, ConnectionState.ACTIVE)),
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.SLACK,
                                "Slack",
                                null,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.NOT_ENABLED,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null,
                                null,
                                null,
                                ProviderReference.Origin.of(
                                                "offer:" + IntegrationKind.SLACK.name(), IntegrationKind.SLACK, null)
                                        .tool(null, false)));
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
                        new DisconnectEffectsDTO(List.of(Erased.PRACTICE_RESULTS), List.of(Kept.WORKSPACE), List.of()));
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

    /** The owners erase the data of a whole family, so the other tool of the family waits too. */
    @Test
    void catalogOffersNothingInAFamilyWhileADueErasureIsNotDone() {
        var due = Instant.EPOCH.plusSeconds(7);
        when(erasures.isDue(due)).thenReturn(true);
        when(tools.connectableKinds())
                .thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.OUTLINE));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.GITLAB, due),
                        // A later connection of the same tool. Its data is gone.
                        removed(9, IntegrationKind.GITLAB, null)));

        offer(IntegrationKind.GITLAB, IntegrationKind.OUTLINE);
        assertThat(catalog.catalog(1L))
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
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(
                        removed(8, IntegrationKind.GITLAB, due), row(IntegrationKind.GITLAB, ConnectionState.ACTIVE)));

        offer(IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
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
                lifecycleGeneration,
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
                null);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(removed));

        run(IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .containsExactly(new IntegrationCatalogEntryDTO(
                        IntegrationKind.GITLAB,
                        "GitLab",
                        null,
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
    void catalogKeepsTheLastRemovedInstallationForRepairAndAllowsAnotherScm() {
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
                null);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(older, latest));

        offer(IntegrationKind.GITLAB);
        assertThat(catalog.catalog(1L))
                .containsExactly(
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITHUB,
                                "GitHub",
                                null,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.NOT_ENABLED,
                                9L,
                                ConnectionState.DISCONNECTED,
                                true,
                                false,
                                null,
                                null,
                                null,
                                "\"6\"",
                                ConnectionSummaryDTO.reference(
                                        9L, config(IntegrationKind.GITHUB, true), null, ConnectionState.DISCONNECTED)),
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITLAB,
                                "GitLab",
                                null,
                                IntegrationNextAction.NONE,
                                IntegrationNoActionReason.CHOSEN_WITH_WORKSPACE,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null,
                                null,
                                null,
                                ProviderReference.Origin.of(
                                                "offer:" + IntegrationKind.GITLAB.name(), IntegrationKind.GITLAB, null)
                                        .tool(null, false)));
    }

    @Test
    void catalogNamesNothingToDoAtTheProviderForAnAppInstallation() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB));
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection()))
                .thenReturn(List.of(active(IntegrationKind.GITHUB, true)));

        offer(IntegrationKind.GITHUB);
        assertThat(catalog.catalog(1L)).singleElement().satisfies(entry -> {
            assertThat(entry.managedAtProvider()).isTrue();
            assertThat(entry.credentialsStored()).isFalse();
            assertThat(entry.disconnectEffects())
                    .isEqualTo(new DisconnectEffectsDTO(
                            List.of(Erased.PRACTICE_RESULTS), List.of(Kept.WORKSPACE), List.of()));
        });
    }

    @Test
    void catalogLeavesNoStepAtTheProviderWhenTheDisconnectAlsoRevokesTheToken() {
        when(tools.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        var row = active(IntegrationKind.GITLAB, false);
        when(connectionRepository.findSummaryRows(eq(1L), anyCollection())).thenReturn(List.of(row));
        when(endingTokens.endsWith(row.id(), row.kind(), row.config())).thenReturn(true);
        offer(IntegrationKind.GITLAB);

        assertThat(catalog.catalog(1L)).singleElement().satisfies(entry -> {
            assertThat(entry.disconnectEffects())
                    .isEqualTo(new DisconnectEffectsDTO(
                            List.of(Erased.PRACTICE_RESULTS), List.of(Kept.WORKSPACE), List.of()));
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

        assertThat(catalog.catalog(1L)).singleElement().satisfies(entry -> {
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
                        List.of(Erased.PRACTICE_RESULTS),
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
            case "FIGMA" -> new TestTool.Settings(null);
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
                                null)));

        assertThat(catalog.listForWorkspace(7L))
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
                                "\"4\"",
                                ConnectionSummaryDTO.reference(
                                        11L, config(IntegrationKind.GITHUB, true), "acme", ConnectionState.ACTIVE)),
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
                                        "Replace the API key.",
                                        failed,
                                        null),
                                null,
                                "\"5\"",
                                ConnectionSummaryDTO.reference(
                                        12L, config(IntegrationKind.OUTLINE, false), null, ConnectionState.ACTIVE)));
    }

    /** A project that is no longer monitored has no name, so an empty list is not the same as no list. */
    @Test
    void shouldNameTheProjectsOfAProblemThatTheWorkspaceStillMonitors() {
        when(connectionRepository.findSummaryRows(eq(7L), anyCollection()))
                .thenReturn(List.of(gitLabWithoutWebhooksOf(41L, 42L), gitLabWithoutWebhooksOf(43L)));
        when(repositories.names(7L, Set.of(41L, 42L))).thenReturn(List.of("team/api"));
        when(repositories.names(7L, Set.of(43L))).thenReturn(List.of());

        assertThat(catalog.listForWorkspace(7L))
                .extracting(ConnectionSummaryDTO::problem)
                .containsExactly(webhookMissingFor(List.of("team/api")), webhookMissingFor(List.of()));
    }

    private static SummaryRow gitLabWithoutWebhooksOf(Long... projects) {
        return new SummaryRow(
                12,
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
                null);
    }

    private static ConnectionProblemDTO webhookMissingFor(List<String> projects) {
        return new ConnectionProblemDTO(
                ConnectionProblemType.WEBHOOK_UNAVAILABLE,
                ConnectionProblemAction.GRANT_WEBHOOK_ACCESS,
                "Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.",
                Instant.EPOCH,
                projects);
    }
}
