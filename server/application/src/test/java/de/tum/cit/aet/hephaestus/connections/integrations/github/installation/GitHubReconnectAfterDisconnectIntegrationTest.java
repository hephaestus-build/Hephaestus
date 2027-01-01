package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationEventDTO.GitHubAccountDTO;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/**
 * An admin disconnected GitHub and connects it again. GitHub reports the new installation twice, in any order: as the
 * {@code installation.created} webhook and as the admin's return to the OAuth callback.
 */
class GitHubReconnectAfterDisconnectIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** A spy, because the server's start matches the bean to GitHub's declaration. */
    @MockitoSpyBean
    private GitHubAppTokenService installationTokens;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OAuthStateService states;

    @Autowired
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private RecordedConnections recordedConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private ProviderEventStore inbox;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private GitHubInstallations gitHubInstallations;

    @Autowired
    private GitHubPendingInstallationJob pendingInstallations;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private IdentityRepository identities;

    /** The account that has the app installed. */
    private record GitHubAccount(long id, String login, String type) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void tearDown() {
        reset(userAuthorization);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldConnectTheSameWorkspaceWhenTheWebhookArrivesBeforeTheCallback(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();

        deliver(created(installation, account));
        assertThat(recordedConnections.findInstallationWorkspaceId(installation).flatMap(workspaces::findById))
                .as("the installation waits for a person")
                .isEmpty();
        URI landing = callback(state, installation, account);

        assertConnected(workspace, installation, account, landing);
        assertThat(status(installation)).contains(GitHubInstallationStatus.ADOPTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldConnectTheSameWorkspaceWhenTheCallbackArrivesBeforeTheWebhook(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();

        URI landing = callback(state, installation, account);
        deliver(created(installation, account));

        assertConnected(workspace, installation, account, landing);
        if ("Organization".equals(accountType)) {
            var reconnected = reload(workspace);
            var active = connections
                    .findActive(workspace.getId(), IntegrationKind.GITHUB)
                    .orElseThrow();
            assertThat(Objects.requireNonNull(active.getRoot()).nativeId()).isEqualTo(account.id());
            assertThat(reconnected.getMembershipConnectionId())
                    .as("connecting an installation to an existing workspace preserves the designated roster")
                    .isEqualTo(workspace.getMembershipConnectionId());
            assertThat(WorkspaceTestFixtures.organizationOf(reconnected)).isNull();
        }
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheWebhookForARetryWhenItArrivesBeforeTheDisconnectErasedTheData() {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = connectedWorkspace(admin, account);
        var ended = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        connectionLifecycle.disconnect(ended, byAdmin(), strategy);
        long installation = newId();
        doReturn(false).when(installationTokens).isInstallationSuspended(installation);
        String delivery = queued(installation, account);

        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(jdbc.queryForMap(
                        "SELECT state, attempt, failures, transient_since IS NOT NULL AS waits FROM provider_event"
                                + " WHERE delivery_key = ?",
                        delivery))
                .as("the delivery waits for the erasure, and the wait does not count as a failure")
                .containsEntry("state", "QUEUED")
                .containsEntry("attempt", 1)
                .containsEntry("failures", 0)
                .containsEntry("waits", true);
        assertThat(connections.findByWorkspaceId(workspace.getId()))
                .as("the new installation has no connection beside the kept data")
                .singleElement()
                .satisfies(kept -> {
                    assertThat(kept.getId()).isEqualTo(ended.getId());
                    assertThat(kept.getState()).isEqualTo(ConnectionState.DISCONNECTED);
                    assertThat(kept.getEraseAfter()).isNotNull();
                });
        assertThat(recordedConnections.findInstallationWorkspaceId(installation))
                .isEmpty();
        assertThat(status(installation)).isEmpty();

        assertThat(erasures.eraseDue(workspace.getId(), ended.getId())).isEqualTo(ConnectionErasures.Outcome.DONE);
        jdbc.update("UPDATE provider_event SET available_at = clock_timestamp() WHERE delivery_key = ?", delivery);
        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(jdbc.queryForObject(
                        "SELECT state FROM provider_event WHERE delivery_key = ?", String.class, delivery))
                .isEqualTo("DONE");
        assertThat(status(installation))
                .as("the installation waits for a person, as after every disconnect")
                .contains(GitHubInstallationStatus.PENDING);
        assertThat(recordedConnections.findInstallationWorkspaceId(installation))
                .isEmpty();

        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();
        URI landing = callback(state, installation, account);

        assertConnected(workspace, installation, account, landing);
        assertThat(status(installation)).contains(GitHubInstallationStatus.ADOPTED);
    }

    private enum FirstReport {
        WEBHOOK,
        CALLBACK
    }

    /** The history goes before each report, so a decision that needs it fails here. */
    @ParameterizedTest
    @CsvSource({"WEBHOOK, Organization", "WEBHOOK, User", "CALLBACK, Organization", "CALLBACK, User"})
    void shouldEndTheSameWithoutTheHistoryWhicheverReportArrivesFirst(FirstReport first, String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var workspace = disconnectedWorkspace(admin, account);
        long earlier = Long.parseLong(Objects.requireNonNull(
                connections.findByWorkspaceId(workspace.getId()).getFirst().getProviderAccountId()));
        long installation = newId();

        forgetHistory(workspace);
        if (first == FirstReport.WEBHOOK) {
            deliver(created(installation, account));
            assertThat(status(installation))
                    .as("nobody is connecting yet, so it waits only because an admin disconnected the earlier one")
                    .contains(GitHubInstallationStatus.PENDING);
            assertThat(recordedConnections.findInstallationWorkspaceId(installation))
                    .isEmpty();
        }
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();
        forgetHistory(workspace);
        URI landing = callback(state, installation, account);
        forgetHistory(workspace);
        if (first == FirstReport.CALLBACK) deliver(created(installation, account));
        assertConnected(workspace, installation, account, landing);

        forgetHistory(workspace);
        binding.end(earlier);
        forgetHistory(workspace);
        deliver(created(installation, account));
        forgetHistory(workspace);
        restart(account, installation);

        assertConnected(workspace, installation, account, landing);
        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getStatus)
                .contains(Workspace.WorkspaceStatus.ACTIVE);

        forgetHistory(workspace);
        binding.end(installation);
        forgetHistory(workspace);
        deliver(created(installation, account));

        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        var closed = workspaces.findById(workspace.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
        assertThat(closed.getClosingAt()).isNotNull();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldConnectTheOlderOfTwoDisconnectedInstallationsOnlyWhenAPersonConnectsIt(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var workspace = disconnectedWorkspace(admin, account);
        long older = Long.parseLong(Objects.requireNonNull(
                connections.findByWorkspaceId(workspace.getId()).getFirst().getProviderAccountId()));
        long newer = newId();
        callback(
                states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                        .value(),
                newer,
                account);
        disconnect(workspace);

        restart(account, older, newer);
        deliver(created(older, account));
        deliver(created(newer, account));

        assertThat(connections.findByWorkspaceId(workspace.getId()))
                .as("no report of GitHub connects either installation")
                .extracting(Connection::getProviderAccountId, Connection::getState)
                .containsExactlyInAnyOrder(
                        tuple(Long.toString(older), ConnectionState.DISCONNECTED),
                        tuple(Long.toString(newer), ConnectionState.DISCONNECTED));
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());

        releaseRemoval(older);
        URI landing = callback(
                states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                        .value(),
                older,
                account);
        assertConnected(workspace, older, account, landing);

        restart(account, older, newer);
        deliver(created(newer, account));
        assertConnected(workspace, older, account, landing);
    }

    @Test
    void shouldLeaveNothingToConnectWhenGitHubRemovesAnInstallationThatWaits() {
        var admin = admin();
        var account = account("Organization", admin);
        disconnectedWorkspace(admin, account);
        long installation = newId();
        deliver(created(installation, account));
        assertThat(status(installation)).contains(GitHubInstallationStatus.PENDING);

        binding.end(installation);

        assertThat(status(installation)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldRecognizeTheAccountByItsIdWhenItsLoginChanged(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        disconnectedWorkspace(admin, account);
        long renamed = newId();
        long stranger = newId();

        deliver(created(renamed, new GitHubAccount(account.id(), "renamed-" + newId(), account.type())));
        deliver(created(stranger, new GitHubAccount(newId(), account.login(), account.type())));

        assertThat(recordedConnections.findInstallationWorkspaceId(renamed).flatMap(workspaces::findById))
                .as("the account of the disconnected workspace")
                .isEmpty();
        assertThat(status(renamed)).contains(GitHubInstallationStatus.PENDING);
        assertThat(recordedConnections.findInstallationWorkspaceId(stranger).flatMap(workspaces::findById))
                .as("another account that has the login now")
                .isPresent();
    }

    @Test
    void shouldReopenTheWorkspaceOfAPersonalAccountThatInstallsTheAppAgainUnderAnotherLogin() {
        var person = admin();
        var account = account("User", person);
        var workspace = connectedWorkspace(person, account);
        long first = installationOf(workspace);
        binding.end(first);
        lifecycle.scheduleErasure(WorkspaceContext.fromWorkspace(reload(workspace), Set.of(), null));
        assertThat(gitHubInstallations.findReopeningPerson(workspace.getId())).contains(account.id());
        var renamed = new GitHubAccount(account.id(), "renamed-" + newId(), account.type());
        long next = newId();

        deliver(created(next, renamed));

        var reopened = reload(workspace);
        assertThat(reopened.getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(reopened.getClosingAt()).isNull();
        assertThat(reopened.getEraseAfter()).as("the erasure date goes").isNull();
        assertThat(reopened.getAccountLogin()).isEqualTo(workspace.getAccountLogin());
        assertThat(installationOf(workspace)).isEqualTo(next);
        assertThat(status(next)).contains(GitHubInstallationStatus.ADOPTED);
        assertThat(workspaceIdsOf(account)).containsExactly(workspace.getId());
    }

    @Test
    void shouldKeepTheWorkspaceOfAPersonalAccountOpenWhenTheUninstallArrivesAfterTheNewInstallation() {
        var person = admin();
        var account = account("User", person);
        var workspace = connectedWorkspace(person, account);
        long first = installationOf(workspace);
        long next = newId();

        deliver(created(next, account));
        binding.end(first);

        assertThat(reload(workspace).getStatus()).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(installationOf(workspace)).isEqualTo(next);
        assertThat(workspaceIdsOf(account)).containsExactly(workspace.getId());
    }

    @Test
    void shouldKeepAnAdminsPauseWhenTheClosedWorkspaceOfAPersonalAccountReopens() {
        var person = admin();
        var account = account("User", person);
        var workspace = connectedWorkspace(person, account);
        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
        binding.end(installationOf(workspace));

        deliver(created(newId(), account));

        assertThat(reload(workspace).getClosingAt()).isNull();
        assertThat(reload(workspace).getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldGiveAPersonWhoLeftTheClosedWorkspaceTheirOwnWorkspace() {
        var person = admin();
        var account = account("User", person);
        var workspace = connectedWorkspace(person, account);
        jdbc.update(
                "UPDATE membership SET left_at = GREATEST(now(), joined_at) WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                accountId(person));
        binding.end(installationOf(workspace));
        assertThat(gitHubInstallations.findReopeningPerson(workspace.getId())).isEmpty();
        long next = newId();

        deliver(created(next, account));

        assertThat(recordedConnections.findInstallationWorkspaceId(next))
                .isPresent()
                .get()
                .isNotEqualTo(workspace.getId());
        assertThat(reload(workspace).getClosingAt()).isNotNull();
    }

    @Test
    void shouldNotReopenAWorkspaceThatAnotherAccountUsedToo() {
        var person = admin();
        var account = account("User", person);
        var workspace = connectedWorkspace(person, account);
        // An earlier version let an admin connect the workspace to another account.
        jdbc.update(
                "INSERT INTO github.installation(installation_id, account_id, account_type, status, received_at, workspace_id)"
                        + " VALUES (?, ?, 'ORGANIZATION', 'ADOPTED', now(), ?)",
                newId(),
                newId(),
                workspace.getId());
        binding.end(installationOf(workspace));
        assertThat(gitHubInstallations.findReopeningPerson(workspace.getId())).isEmpty();
        long next = newId();

        deliver(created(next, account));

        assertThat(recordedConnections.findInstallationWorkspaceId(next)).isNotEqualTo(Optional.of(workspace.getId()));
        assertThat(reload(workspace).getClosingAt()).isNotNull();
    }

    @Test
    void shouldLeaveTheClosedWorkspaceWhenThePersonConnectedTheAccountToAnotherOne() {
        var person = admin();
        var account = account("User", person);
        var closed = connectedWorkspace(person, account);
        binding.end(installationOf(closed));
        var other = neverConnectedWorkspace(person);
        long next = newId();
        callback(
                states.issue(other.getId(), IntegrationKind.GITHUB, accountId(person))
                        .value(),
                next,
                account);

        deliver(created(next, account));

        assertThat(installationOf(other)).isEqualTo(next);
        assertThat(reload(closed).getClosingAt()).isNotNull();
        assertThat(gitHubInstallations.findReopeningPerson(closed.getId())).isEmpty();
    }

    @Test
    void shouldConnectTheOtherWorkspaceOfAPersonWhenTheWebhookArrivesBeforeTheirCallback() {
        var person = admin();
        var account = account("User", person);
        var closed = connectedWorkspace(person, account);
        binding.end(installationOf(closed));
        var other = neverConnectedWorkspace(person);
        String state = states.issue(other.getId(), IntegrationKind.GITHUB, accountId(person))
                .value();
        long next = newId();

        deliver(created(next, account));

        assertThat(status(next)).contains(GitHubInstallationStatus.PENDING);
        assertThat(callback(state, next, account)).hasParameter("status", "success");
        assertThat(installationOf(other)).isEqualTo(next);
        assertThat(reload(closed).getClosingAt()).isNotNull();
    }

    @Test
    void shouldGiveAPersonalAccountItsOwnWorkspaceWhileTheDeletionOfTheClosedOneRuns() {
        var person = admin();
        var account = account("User", person);
        var deleted = connectedWorkspace(person, account);
        binding.end(installationOf(deleted));
        jdbc.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", deleted.getId());
        assertThat(gitHubInstallations.findReopeningPerson(deleted.getId())).isEmpty();
        long next = newId();

        deliver(created(next, account));

        assertThat(recordedConnections.findInstallationWorkspaceId(next))
                .as("the deletion does not take the new installation along")
                .isPresent()
                .get()
                .isNotEqualTo(deleted.getId());
        assertThat(reload(deleted).getClosingAt()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveTheInstallationOfAnOrganizationWaitingWhileTheDeletionOfItsWorkspaceRuns(boolean uninstalled) {
        var admin = admin();
        var account = account("Organization", admin);
        var deleted = connectedWorkspace(admin, account);
        long first = installationOf(deleted);
        if (uninstalled) binding.end(first);
        jdbc.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", deleted.getId());
        long next = newId();

        deliver(created(next, account));
        restart(account, next);

        assertThat(recordedConnections.findInstallationWorkspaceId(next))
                .as("the deletion would uninstall it")
                .isEmpty();
        assertThat(status(next)).contains(GitHubInstallationStatus.PENDING);
        assertThat(reload(deleted).getClosingAt() != null)
                .as("the workspace does not reopen")
                .isEqualTo(uninstalled);
        assertThat(workspaceIdsOf(account)).containsExactly(deleted.getId());
    }

    @UnboundEntryPoint
    @Test
    void shouldGiveAnOrganizationANewWorkspaceAfterTheDeletionOfItsFormerOneEnded() {
        var admin = admin();
        var account = account("Organization", admin);
        var deleted = connectedWorkspace(admin, account);
        binding.end(installationOf(deleted));
        jdbc.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", deleted.getId());
        long next = newId();
        deliver(created(next, account));
        doReturn(new AppInstallation(
                        next,
                        account.type(),
                        new AppInstallation.Account(account.id(), account.login(), null),
                        null,
                        null))
                .when(installationTokens)
                .installation(next);

        decidePending();
        assertThat(recordedConnections.findInstallationWorkspaceId(next))
                .as("the deletion still runs")
                .isEmpty();
        assertThat(lifecycle.purgeWorkspace(
                        WorkspaceContext.fromWorkspace(reload(deleted), Set.of(), null), ownerOf(deleted)))
                .isTrue();
        decidePending();

        assertThat(recordedConnections.findInstallationWorkspaceId(next))
                .isPresent()
                .get()
                .isNotEqualTo(deleted.getId());
        assertThat(status(next)).contains(GitHubInstallationStatus.ADOPTED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation WHERE kind = 'GITHUB' AND resource_id = ?",
                        Integer.class,
                        Long.toString(next)))
                .as("the deletion does not uninstall the new installation")
                .isZero();
    }

    /** The end of the connection freed the organization, and nobody can connect GitHub in that workspace again. */
    @ParameterizedTest
    @ValueSource(strings = {"Organization", "User"})
    void shouldGiveTheInstallationItsOwnWorkspaceWhenTheOneBeingDeletedHasNoConnectionLeft(String accountType) {
        var admin = admin();
        var account = account(accountType, admin);
        var deleted = disconnectedWorkspace(admin, account);
        jdbc.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", deleted.getId());
        long next = newId();

        deliver(created(next, account));

        assertThat(recordedConnections.findInstallationWorkspaceId(next))
                .isPresent()
                .get()
                .isNotEqualTo(deleted.getId());
        assertThat(connections.findActive(deleted.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldRefuseThePersonWhoConnectsAWorkspaceThatAnOwnerDeletedInTheMeantime() {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        String state = states.issue(workspace.getId(), IntegrationKind.GITHUB, accountId(admin))
                .value();
        jdbc.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", workspace.getId());
        deliver(created(installation, account));

        URI landing = callback(state, installation, account);

        assertThat(landing.toString()).doesNotContain("status=success");
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .as("the deletion would uninstall it")
                .isEmpty();
        assertThat(status(installation)).as("it still can get a workspace").contains(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldLetTheWebhookWaitForThePersonWhoIsConnectingTheInstallation() throws Exception {
        var admin = admin();
        var account = account("User", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();

        connectWhile(() -> deliver(created(installation, account)), workspace, installation, account);

        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
        assertThat(status(installation)).contains(GitHubInstallationStatus.ADOPTED);
    }

    @Test
    void shouldCloseTheWorkspaceWhenGitHubRemovesTheInstallationThatAPersonIsConnecting() throws Exception {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        deliver(created(installation, account));

        connectWhile(() -> binding.end(installation), workspace, installation, account);

        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getStatus)
                .contains(Workspace.WorkspaceStatus.SUSPENDED);
    }

    @Test
    void shouldKeepAnInstallationWaitingWhileItsWorkspaceIsSuspended() {
        var admin = admin();
        var account = account("Organization", admin);
        var workspace = disconnectedWorkspace(admin, account);
        long installation = newId();
        deliver(created(installation, account));
        lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());

        deliver(created(installation, account));

        assertThat(recordedConnections.findInstallationWorkspaceId(installation))
                .isEmpty();
        assertThat(status(installation)).contains(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldCreateNoWorkspaceForAnInstallationThatAnInstanceAdminDeclined() {
        var account = account("Organization", admin());
        long installation = newId();
        transactions.executeWithoutResult(status -> gitHubInstallations.recordPending(
                installation, account.id(), account.login(), GitHubAccountType.ORGANIZATION));
        jdbc.update(
                "UPDATE github.installation SET status = 'DECLINED', decided_at = now() WHERE installation_id = ?",
                installation);

        deliver(created(installation, account));

        assertThat(recordedConnections.findInstallationWorkspaceId(installation))
                .isEmpty();
        assertThat(status(installation)).contains(GitHubInstallationStatus.DECLINED);
    }

    @Test
    void shouldRecordAnInstallationWhoseConnectionEndedBeforeInstallationsWereRecorded() {
        var admin = admin();
        var account = account("User", admin);
        var workspace = disconnectedWorkspace(admin, account);
        jdbc.update("DELETE FROM github.installation WHERE workspace_id = ?", workspace.getId());
        long first = Long.parseLong(connections.findByWorkspaceId(workspace.getId()).stream()
                .map(Connection::getProviderAccountId)
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow());

        deliver(created(first, account));
        long installation = newId();
        deliver(created(installation, account));

        assertThat(status(installation)).contains(GitHubInstallationStatus.PENDING);
        assertThat(recordedConnections.findInstallationWorkspaceId(installation))
                .isEmpty();
    }

    private void decidePending() {
        ScheduledLocks.free(jdbc, GitHubPendingInstallationJob.class, "decidePending");
        pendingInstallations.decidePending();
    }

    private Workspace reload(Workspace workspace) {
        return workspaces.findById(workspace.getId()).orElseThrow();
    }

    private long installationOf(Workspace workspace) {
        return Long.parseLong(Objects.requireNonNull(connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow()
                .getProviderAccountId()));
    }

    /** By the immutable ID, so a workspace under another login counts too. */
    private List<@Nullable Long> workspaceIdsOf(GitHubAccount account) {
        return jdbc.queryForList(
                "SELECT DISTINCT workspace_id FROM github.installation WHERE account_id = ? AND workspace_id IS NOT NULL",
                Long.class,
                account.id());
    }

    /** Starts {@code other} while a person's connection holds the installation, and ends when both have finished. */
    private void connectWhile(Runnable other, Workspace workspace, long installation, GitHubAccount account)
            throws Exception {
        var verified = new VerifiedInstallation(new InstallationData(
                installation,
                account.id(),
                account.login(),
                GitHubAccountType.valueOf(account.type().toUpperCase(Locale.ROOT)),
                null,
                List.of(),
                null));
        var thread = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiting = Objects.requireNonNull(transactions.execute(status -> {
                copies.holdForCapture();
                return binding.connect(verified, workspace.getId(), () -> {
                    int backend = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    Future<?> started = thread.submit(other);
                    await().atMost(Duration.ofSeconds(30)).pollInSameThread().until(() -> {
                        assertThat(started.isDone())
                                .as("it must wait for the person")
                                .isFalse();
                        // The statistics view keeps the sessions of its first read in a transaction, and the waiter can
                        // open a new one.
                        jdbc.execute("SELECT pg_stat_clear_snapshot()");
                        return Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                backend));
                    });
                    connect.withInstallation(
                            workspace.getId(),
                            new GitHubAppConfig(installation, 1L, null),
                            account.login(),
                            "connected-by-a-person-" + installation);
                    return started;
                });
            }));
            waiting.get(30, TimeUnit.SECONDS);
        } finally {
            thread.shutdownNow();
        }
    }

    private void assertConnected(Workspace workspace, long installation, GitHubAccount account, URI landing) {
        assertThat(landing).as("what the admin sees").hasParameter("status", "success");
        assertThat(recordedConnections.findInstallationWorkspaceId(installation).flatMap(workspaces::findById))
                .as("the installation belongs to the workspace that the admin reconnected")
                .map(Workspace::getId)
                .contains(workspace.getId());
        assertThat(connections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .map(Connection::getProviderAccountId)
                .contains(Long.toString(installation));
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(account.login()))
                .as("no second workspace")
                .extracting(Workspace::getId)
                .containsExactly(workspace.getId());
    }

    private User admin() {
        User admin = persistUser("reconnect-" + newId());
        // An OAuth state is valid only for an active account.
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, admin);
        return admin;
    }

    private static GitHubAccount account(String type, User admin) {
        return "User".equals(type)
                ? new GitHubAccount(admin.getNativeId(), admin.getLogin(), type)
                : new GitHubAccount(newId(), "reconnect-org-" + newId(), type);
    }

    private Workspace neverConnectedWorkspace(User owner) {
        String slug = "other-" + newId();
        return createWorkspace(slug, slug, slug, AccountType.USER, owner);
    }

    /** A workspace that its first installation created, and that its admin then disconnected from GitHub. */
    private Workspace disconnectedWorkspace(User admin, GitHubAccount account) {
        var workspace = connectedWorkspace(admin, account);
        disconnect(workspace);
        return workspace;
    }

    private Workspace connectedWorkspace(User admin, GitHubAccount account) {
        long first = newId();
        deliver(created(first, account));
        var workspace = recordedConnections
                .findInstallationWorkspaceId(first)
                .flatMap(workspaces::findById)
                .orElseThrow();
        ensureMembership(workspace, admin, Membership.WorkspaceRole.OWNER);
        return workspace;
    }

    private void disconnect(Workspace workspace) {
        var connection = connections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        ConnectionFixtures.disconnect(connectionLifecycle, erasures, connection, byAdmin(), strategy);
    }

    private static Cause byAdmin() {
        return Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null);
    }

    /** An instance admin reviewed the removal at GitHub and released the installation. */
    private void releaseRemoval(long installation) {
        jdbc.update(
                "DELETE FROM provider_resource_operation WHERE kind = 'GITHUB' AND resource_id = ?",
                Long.toString(installation));
    }

    /** The server start. GitHub lists the installations of the account as active. */
    private void restart(GitHubAccount account, long... installations) {
        String listed = LongStream.of(installations)
                .mapToObj(installation -> """
                        {"id":%d,"repository_selection":"all","account":{"id":%d,"login":"%s","type":"%s"}}
                        """.formatted(installation, account.id(), account.login(), account.type()))
                .collect(Collectors.joining(",", "[", "]"));
        var appTokens = mock(GitHubAppTokenService.class);
        when(appTokens.isAppConfigured()).thenReturn(true);
        ExchangeFilterFunction github = (request, _) -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(
                        request.url().getPath().endsWith("/installations")
                                ? listed
                                : "{\"id\":1,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}")
                .build());
        new GitHubInstallationReconciler(appTokens, binding, GitHubAppCallsFixture.over(github)).reconcile();
        // The start only logs a failure. It asks this after it reported the installation.
        for (long installation : installations) verify(appTokens).isInstallationSuspended(installation);
    }

    private void forgetHistory(Workspace workspace) {
        jdbc.update("DELETE FROM connection_audit WHERE workspace_id = ?", workspace.getId());
    }

    private Optional<GitHubInstallationStatus> status(long installation) {
        return Objects.requireNonNull(transactions.execute(status -> gitHubInstallations.status(installation)));
    }

    /** The webhook as the inbox delivers it. GitHub reports the installation as active. */
    private void deliver(GitHubInstallationEventDTO event) {
        handle(new GitHubInstallationEventHandler(binding, mock(GitHubAppTokenService.class)), event, Instant.now());
    }

    /** Stores the {@code installation.created} webhook in the inbox, and returns its delivery key. */
    private String queued(long installation, GitHubAccount account) {
        String delivery = UUID.randomUUID().toString();
        byte[] payload = """
                {"action":"created","installation":{"id":%d,"app_id":1,"target_type":"%s","repository_selection":"all",
                 "account":{"id":%d,"login":"%s","type":"%s"}},"repositories":[]}
                """.formatted(installation, account.type(), account.id(), account.login(), account.type())
                .getBytes(StandardCharsets.UTF_8);
        inbox.store(List.of(new InboxArrivals.Arrival(
                null,
                IntegrationKind.GITHUB,
                "github.?.?.installation",
                delivery,
                false,
                ProviderEvents.from("https://github.com"),
                payload)));
        return delivery;
    }

    private static GitHubInstallationEventDTO created(long installation, GitHubAccount account) {
        return new GitHubInstallationEventDTO(
                "created",
                new GitHubInstallationDTO(
                        installation,
                        1L,
                        account.type(),
                        Map.of(),
                        List.of(),
                        new GitHubAccountDTO(account.id(), account.login(), account.type(), ""),
                        null),
                List.of());
    }

    /** The admin returns from GitHub in the browser that started the connection. */
    private URI callback(String state, long installation, GitHubAccount account) {
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installation))
                .thenReturn(Optional.of(new UserInstallation(
                        installation, account.type(), new UserInstallation.Account(account.id(), account.login()))));
        when(userAuthorization.ownsOrganization("ghu_user", account.login())).thenReturn(true);
        when(userAuthorization.userId("ghu_user")).thenReturn(account.id());
        doReturn(new AppInstallation(
                        installation,
                        account.type(),
                        new AppInstallation.Account(account.id(), account.login(), null),
                        null,
                        null))
                .when(installationTokens)
                .installation(installation);
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/github")
                        .queryParam("state", state)
                        .queryParam("code", "code-1")
                        .queryParam("installation_id", installation)
                        .queryParam("setup_action", "install")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(state), OAuthBrowserBinding.cookieValue(state))
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus()
                .isFound()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getLocation());
    }

    private static long newId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
    }
}
