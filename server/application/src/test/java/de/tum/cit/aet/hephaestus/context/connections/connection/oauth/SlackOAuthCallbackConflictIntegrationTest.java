package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps.Registration;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.OAuthBrowserBinding;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRows;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient.OAuthV2Access;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.util.UriComponentsBuilder;

class SlackOAuthCallbackConflictIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String GENERIC_CONFLICT = "This Slack workspace is already connected to another workspace in"
            + " Hephaestus. Disconnect Slack there first, or ask an instance admin.";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private OAuthStateService oauthStateService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private IdentityRepository identityLinks;

    @Autowired
    private SlackOAuthClient slackOAuthClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private SystemSecrets secrets;

    private String team;

    private UUID register(Workspace workspace) {
        var app = WorkFixtures.slackApp(workspace.getId());
        app.signWith(secrets, "test");
        return app.id();
    }

    @Autowired
    private PublicApiUrls publicApiUrls;

    @BeforeEach
    void setUp() {
        connectionRepository = fixtureSql.asWorkspaceCaller(connectionRepository);
        recorder = fixtureSql.asWorkspaceCaller(recorder);
        PublicAddressRows.belongTo(jdbcTemplate, publicApiUrls);
        team = "T" + System.nanoTime();
        when(slackOAuthClient.botIdentity(any()))
                .thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        when(slackOAuthClient.exchangeCode(any(), any(), any())).thenAnswer(this::access);
    }

    @AfterEach
    void tearDown() {
        reset(slackOAuthClient);
    }

    @Test
    void shouldExchangeNoCodeUntilTheDatabaseBelongsToThisAddress() {
        ProviderUser admin = accountHolder("moved");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        Connection existing = connectSlack(workspace, ConnectionState.ACTIVE);
        PublicAddressRows.store(jdbcTemplate, "https://old.example.org");

        ProblemDetail problem = jsonCallback(workspace, admin);

        assertThat(problem.getProperties()).containsEntry("callbackError", "public_address_not_confirmed");
        verifyNoInteractions(slackOAuthClient);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation_owner WHERE connection_id = ?",
                        Long.class,
                        existing.getId()))
                .isZero();

        PublicAddressRows.belongTo(jdbcTemplate, publicApiUrls);

        assertThat(reauthorize(workspace, admin, existing).hasCredentials()).isTrue();
    }

    @Test
    void shouldHideOwnerWorkspaceWhenCallerDoesNotAdministerIt() {
        Workspace source = workspaceOwnedBy(accountHolder("source-owner"), "Staging");
        connectSlack(source, ConnectionState.ACTIVE);
        ProviderUser stranger = accountHolder("target-owner");
        Workspace target = workspaceOwnedBy(stranger, "Intro Course");

        ProblemDetail problem = jsonCallback(target, stranger);

        assertThat(problem.getDetail()).isEqualTo(GENERIC_CONFLICT);
        // The error code and the request reference that every problem carries; nothing names the owner's workspace.
        assertThat(problem.getProperties())
                .containsOnlyKeys("callbackError", "requestId")
                .containsEntry("callbackError", "connected_elsewhere");
        assertThat(connectionRepository.findActive(target.getId(), IntegrationKind.SLACK))
                .isEmpty();
        assertThat(connectionRepository.findActive(source.getId(), IntegrationKind.SLACK))
                .isPresent();
    }

    @Test
    void shouldNotNameTheOtherWorkspaceEvenToItsAdministrator() {
        ProviderUser admin = accountHolder("admin");
        Workspace source = workspaceOwnedBy(admin, "Staging");
        connectSlack(source, ConnectionState.ACTIVE);
        Workspace target = workspaceOwnedBy(admin, "Intro Course");

        String issued = state(target, admin);

        URI location = webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/slack")
                        .queryParam("state", issued)
                        .queryParam("code", "code")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus()
                .isFound()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getLocation();

        assertThat(location).isNotNull();
        Map<String, String> query = new HashMap<>();
        UriComponentsBuilder.fromUri(location)
                .build()
                .getQueryParams()
                .forEach((name, values) ->
                        query.put(name, URLDecoder.decode(values.getFirst(), StandardCharsets.UTF_8)));
        assertThat(query)
                .containsEntry("status", "error")
                .containsEntry("reason", "connected_elsewhere")
                .containsEntry("kind", "SLACK")
                .containsEntry("workspaceSlug", target.getWorkspaceSlug())
                .hasSize(4);
        assertThat(location.toString()).doesNotContain(source.getWorkspaceSlug(), "Staging");
        assertThat(jsonCallback(target, admin).getDetail()).isEqualTo(GENERIC_CONFLICT);
        assertThat(connectionRepository.findActive(target.getId(), IntegrationKind.SLACK))
                .isEmpty();
    }

    @Test
    void shouldReportTheSameConflictWhenAConcurrentInstallCommitsFirst(@Autowired ConnectionCompletion completion)
            throws Exception {
        ProviderUser stranger = accountHolder("target-owner");
        ProviderUser owner = accountHolder("source-owner");
        Workspace source = workspaceOwnedBy(owner, "Staging");
        Connection racing = connectSlack(source, ConnectionState.DISCONNECTED);
        Workspace target = workspaceOwnedBy(stranger, "Intro Course");
        String issued = state(target, stranger);
        long admin = accountId(owner);
        // The callback is a request of its own, so it has nothing of the workspace that holds the transaction.
        Supplier<ProblemDetail> request = OrganizationJobs.captureSupplier(() -> jsonCallback(issued, 409));
        // The apps differ. Only a real completion takes the team identity lock shared by both apps.
        var loser =
                Objects.requireNonNull(fixtureSql.transactionsOf(source.getId()).execute(status -> {
                    completion.completeConnection(
                            racing,
                            new ConnectFinalization.Completed(
                                    team, new BearerToken("winning-token", null), "Staging", racing.getConfig()),
                            admin);
                    var backend = Objects.requireNonNull(
                            jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    var callback = CompletableFuture.supplyAsync(request);
                    await().atMost(Duration.ofSeconds(30)).until(() -> {
                        assertThat(callback)
                                .as("callback finished without waiting for the concurrent install")
                                .isNotDone();
                        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                                "SELECT EXISTS (SELECT FROM pg_locks WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                backend));
                    });
                    return callback;
                }));

        ProblemDetail problem = loser.get(30, TimeUnit.SECONDS);
        assertThat(problem.getDetail()).isEqualTo(GENERIC_CONFLICT);
        assertThat(problem.getProperties()).containsEntry("callbackError", "connected_elsewhere");
        assertThat(connectionRepository.findActive(target.getId(), IntegrationKind.SLACK))
                .isEmpty();
        assertThat(connectionRepository.findActive(source.getId(), IntegrationKind.SLACK))
                .isPresent();
    }

    @Test
    void shouldKeepTheWorkspaceSlackSettingsWhenItsTeamIsReauthorized() {
        ProviderUser admin = accountHolder("admin");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        Connection existing = connectSlack(workspace, ConnectionState.ACTIVE, 90);

        Connection refreshed = reauthorize(workspace, admin, existing);

        assertThat(refreshed.getConfig())
                .isEqualTo(new SlackConfig(
                        team,
                        "U-BOT",
                        SlackHeldResources.tokenFingerprint("xoxb-test"),
                        "Intro Course",
                        90,
                        null,
                        existing.getAppId()));
    }

    @Test
    void shouldEndTheWarningAndNameThePersonWhenAnActiveTeamIsReauthorized() {
        ProviderUser admin = accountHolder("admin");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        Connection existing = connectSlack(workspace, ConnectionState.ACTIVE);
        existing.setCredentials(new BearerToken("xoxb-refused", null), credentialConverter);
        connectionRepository.saveAndFlush(existing);
        recorder.observeCredential(IntegrationKind.SLACK, workspace.getId(), "xoxb-refused", true);

        Connection refreshed = reauthorize(workspace, admin, existing);

        assertThat(ConnectionFixtures.problemsOf(refreshed)).isEmpty();
        assertThat(ConnectionAuditRows.of(jdbcTemplate, workspace.getId(), existing.getId(), "CREDENTIAL_REPLACED"))
                .singleElement()
                .extracting(ConnectionAuditRows.Row::actorAccountId)
                .isEqualTo(accountId(admin));
    }

    @Test
    void shouldCreateTheConnectionOnlyWhenSlackConfirmsTheFirstTeam() {
        ProviderUser admin = accountHolder("first");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        String issued = state(workspace, admin);
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();

        webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/slack")
                        .queryParam("state", issued)
                        .queryParam("code", "code")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus()
                .isFound()
                .expectBody(Void.class);

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(connection -> {
                    assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
                    assertThat(connection.getProviderAccountId()).isEqualTo(team);
                    assertThat(connection.hasCredentials()).isTrue();
                    assertThat(ConnectionAuditRows.of(
                                    jdbcTemplate, workspace.getId(), connection.getId(), "CREDENTIAL_REPLACED"))
                            .as("the first credential is part of the connect")
                            .isEmpty();
                });
    }

    @Test
    void shouldStartFromTheProviderDefaultsWhenAnUninstalledTeamIsReauthorized() {
        ProviderUser admin = accountHolder("admin");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        Connection existing = connectSlack(workspace, ConnectionState.DISCONNECTED, 90);

        Connection revived = reauthorize(workspace, admin, existing);

        assertThat(revived.getConfig())
                .isEqualTo(new SlackConfig(
                        team,
                        "U-BOT",
                        SlackHeldResources.tokenFingerprint("xoxb-test"),
                        "Intro Course",
                        null,
                        null,
                        existing.getAppId()));
    }

    @Test
    void shouldKeepTheSettingsAndClearTheDateWhenARemovedTeamIsReauthorized() {
        ProviderUser admin = accountHolder("admin");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        Connection existing = removedSlack(workspace, team);

        Connection revived = reauthorize(workspace, admin, existing);

        assertThat(revived.getEraseAfter()).isNull();
        assertThat(revived.getConfig()).isInstanceOfSatisfying(SlackConfig.class, config -> {
            assertThat(config.retentionDays()).isEqualTo(90);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseAnotherTeamWhileTheDataOfARemovedTeamIsStored(boolean callbackNamesTheTeam) {
        ProviderUser admin = accountHolder("another-team");
        Workspace workspace = workspaceOwnedBy(admin, "Removed Slack team");
        long removed = Objects.requireNonNull(
                removedSlack(workspace, team + "-removed").getId());
        String issued = state(workspace, admin);

        webTestClient
                .get()
                .uri(uri -> {
                    uri.path("/oauth/callback/slack")
                            .queryParam("state", issued)
                            .queryParam("code", "code");
                    if (callbackNamesTheTeam) uri.queryParam("team_id", team);
                    return uri.build();
                })
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.callbackError")
                .isEqualTo("removed_data_kept")
                .jsonPath("$.detail")
                .value(
                        String.class,
                        detail -> assertThat(detail)
                                .contains("Connect that one again")
                                .contains("Erase now"));

        if (callbackNamesTheTeam) verifyNoInteractions(slackOAuthClient);
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(kept -> {
                    assertThat(kept.getId()).isEqualTo(removed);
                    assertThat(kept.getState()).isEqualTo(ConnectionState.DISCONNECTED);
                    assertThat(kept.getEraseAfter()).isNotNull();
                });
    }

    @Test
    void shouldRefuseAKnownDifferentTeamBeforeExchangingItsCodeAndCreateNoBotUserFence() {
        ProviderUser admin = accountHolder("different-team");
        Workspace workspace = workspaceOwnedBy(admin, "Existing Slack team");
        connectSlack(workspace, ConnectionState.ACTIVE);
        String differentTeam = team + "-different";
        String issued = state(workspace, admin);
        webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/slack")
                        .queryParam("state", issued)
                        .queryParam("code", "code")
                        .queryParam("team_id", differentTeam)
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        verifyNoInteractions(slackOAuthClient);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation WHERE kind = 'SLACK' AND parent_id = ?",
                        Long.class,
                        differentTeam))
                .isZero();
    }

    @Test
    void shouldNotRevealAnotherWorkspaceFromAnUnverifiedTeamHint() {
        Workspace source = workspaceOwnedBy(accountHolder("hint-source"), "Source");
        connectSlack(source, ConnectionState.ACTIVE);
        ProviderUser stranger = accountHolder("hint-target");
        Workspace target = workspaceOwnedBy(stranger, "Target");
        reset(slackOAuthClient);
        when(slackOAuthClient.exchangeCode(any(), any(), any())).thenThrow(new SlackOAuthException("invalid_code"));
        String issued = state(target, stranger);
        webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/slack")
                        .queryParam("state", issued)
                        .queryParam("code", "invalid")
                        .queryParam("team_id", team)
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.callbackError")
                .isEqualTo("app_refused");
    }

    /** What can end the right to connect between the start and the answer of Slack. */
    private enum Ending {
        ROLE_REMOVED,
        MEMBERSHIP_ENDED,
        ACCOUNT_BLOCKED,
        ACCOUNT_DELETION
    }

    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldAskSlackNothingWhenThePersonMayNoLongerConnect(Ending ending) {
        ProviderUser admin = accountHolder("before-exchange");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        String issued = state(workspace, admin);
        end(ending, workspace, admin);

        switch (ending) {
            case ROLE_REMOVED, MEMBERSHIP_ENDED -> assertNotAllowed(jsonCallback(issued, 403));
            // A state counts only while its account is active.
            case ACCOUNT_BLOCKED, ACCOUNT_DELETION ->
                assertThat(jsonCallback(issued, 400).getProperties()).containsEntry("callbackError", "invalid_state");
        }

        verifyNoInteractions(slackOAuthClient);
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldConnectNothingWhenThePersonLosesTheRightWhileSlackAnswers(Ending ending) {
        ProviderUser admin = accountHolder("during-exchange");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        doAnswer(call -> {
                    end(ending, workspace, admin);
                    return access(call);
                })
                .when(slackOAuthClient)
                .exchangeCode(any(), any(), any());

        assertNotAllowed(jsonCallback(state(workspace, admin), 403));

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldKeepAnActiveConnectionAsItIsWhenThePersonMayNoLongerConnect() {
        ProviderUser admin = accountHolder("reconnect");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        Connection existing = connectSlack(workspace, ConnectionState.ACTIVE);
        doAnswer(call -> {
                    end(Ending.ROLE_REMOVED, workspace, admin);
                    return access(call);
                })
                .when(slackOAuthClient)
                .exchangeCode(any(), any(), any());

        assertNotAllowed(jsonCallback(state(workspace, admin), 403));

        assertThat(connectionRepository.findByWorkspaceId(workspace.getId()))
                .singleElement()
                .satisfies(connection -> {
                    assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
                    assertThat(connection.hasCredentials()).isFalse();
                    assertThat(connection.getLifecycleGeneration()).isEqualTo(existing.getLifecycleGeneration());
                });
    }

    @Test
    void shouldWaitForARoleChangeThatHoldsTheWorkspace() throws Exception {
        ProviderUser admin = accountHolder("role-race");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        assertRefusedAfterWaitingFor(
                workspace,
                admin,
                "SELECT id FROM workspace WHERE id = " + workspace.getId() + " FOR UPDATE",
                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = " + workspace.getId() + " AND account_id = "
                        + accountId(admin));
    }

    /** A block takes no workspace row, so only the account row makes the completion wait. */
    @Test
    void shouldWaitForABlockThatHoldsTheAccount() throws Exception {
        ProviderUser admin = accountHolder("block-race");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        assertRefusedAfterWaitingFor(
                workspace, admin, "UPDATE account SET status = 'BLOCKED' WHERE id = " + accountId(admin));
    }

    /** The other transaction runs its statements while Slack answers, and it commits only when the callback waits. */
    private void assertRefusedAfterWaitingFor(Workspace workspace, ProviderUser admin, String... statements)
            throws Exception {
        String issued = state(workspace, admin);
        try (java.sql.Connection change = dataSource.getConnection()) {
            beginFixtureTransaction(change);
            var changing = new CompletableFuture<String>();
            doAnswer(call -> {
                        try (var statement = change.createStatement()) {
                            for (String sql : statements) statement.execute(sql);
                            try (var xid = statement.executeQuery("SELECT pg_current_xact_id()::xid::text")) {
                                xid.next();
                                changing.complete(xid.getString(1));
                            }
                        }
                        return access(call);
                    })
                    .when(slackOAuthClient)
                    .exchangeCode(any(), any(), any());

            CompletableFuture<ProblemDetail> callback =
                    CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> jsonCallback(issued, 403)));
            awaitBlockedOn(changing.get(30, TimeUnit.SECONDS), callback);
            change.commit();

            assertNotAllowed(callback.get(30, TimeUnit.SECONDS));
        }
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    /** The other transaction keeps the workspace for longer than the pool lets a statement wait for a lock. */
    @Test
    void shouldSendThePersonBackWhenTheWorkspaceStaysBusy() throws Exception {
        ProviderUser admin = accountHolder("busy");
        Workspace workspace = workspaceOwnedBy(admin, "Intro Course");
        String issued = state(workspace, admin);
        try (java.sql.Connection holder = dataSource.getConnection()) {
            beginFixtureTransaction(holder);
            doAnswer(call -> {
                        try (var statement = holder.createStatement()) {
                            statement.execute(
                                    "SELECT id FROM workspace WHERE id = " + workspace.getId() + " FOR NO KEY UPDATE");
                        }
                        return access(call);
                    })
                    .when(slackOAuthClient)
                    .exchangeCode(any(), any(), any());

            URI location = webTestClient
                    .get()
                    .uri(uri -> uri.path("/oauth/callback/slack")
                            .queryParam("state", issued)
                            .queryParam("code", "code")
                            .build())
                    .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                    .accept(MediaType.TEXT_HTML)
                    .exchange()
                    .expectStatus()
                    .isFound()
                    .expectBody(Void.class)
                    .returnResult()
                    .getResponseHeaders()
                    .getLocation();

            assertThat(UriComponentsBuilder.fromUri(Objects.requireNonNull(location))
                            .build()
                            .getQueryParams()
                            .toSingleValueMap())
                    .containsEntry("reason", "busy")
                    .containsEntry("workspaceSlug", workspace.getWorkspaceSlug());
            holder.rollback();
        }
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldRefuseAnInstanceAdminWithoutMembershipOrEmergencyAccess() {
        Workspace workspace = workspaceOwnedBy(accountHolder("team-owner"), "Intro Course");
        long instanceAdmin = Objects.requireNonNull(
                persistInstanceAdmin("instance-admin-" + System.nanoTime()).getId());
        String issued = oauthStateService
                .issue(workspace.getId(), IntegrationKind.SLACK, instanceAdmin, register(workspace))
                .value();

        assertNotAllowed(jsonCallback(issued, 403));
        verifyNoInteractions(slackOAuthClient);
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    /** These raw connections hold a lock across the callback, outside Spring's transaction manager. */
    private static void beginFixtureTransaction(java.sql.Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (var select = connection.prepareStatement(
                "SELECT set_config('row_security', 'on', true), set_config('hephaestus.organization_id', ?, true)")) {
            select.setString(1, Long.toString(OrganizationJobs.requireCurrent().id()));
            select.execute();
        }
    }

    private void end(Ending ending, Workspace workspace, ProviderUser admin) {
        var member = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(admin))
                .orElseThrow();
        var account = accountRepository.findById(accountId(admin)).orElseThrow();
        switch (ending) {
            case ROLE_REMOVED -> member.setRole(Membership.WorkspaceRole.MEMBER);
            case MEMBERSHIP_ENDED -> member.setLeftAt(Instant.now());
            case ACCOUNT_BLOCKED -> account.block();
            case ACCOUNT_DELETION -> account.startDeletion(Instant.now());
        }
        switch (ending) {
            case ROLE_REMOVED, MEMBERSHIP_ENDED -> workspaceMembershipRepository.save(member);
            case ACCOUNT_BLOCKED, ACCOUNT_DELETION -> accountRepository.save(account);
        }
    }

    private OAuthV2Access access(InvocationOnMock call) {
        Registration app = call.getArgument(0);
        return new OAuthV2Access(
                true,
                null,
                "xoxb-test",
                new OAuthV2Access.Team(team, "Intro Course"),
                null,
                null,
                null,
                app.nativeAppId());
    }

    private static void assertNotAllowed(ProblemDetail problem) {
        assertThat(problem.getProperties()).containsEntry("callbackError", "not_allowed");
        assertThat(problem.getDetail())
                .isEqualTo(
                        "You can no longer connect integrations in this workspace. Ask a workspace admin to connect it.");
    }

    private Connection reauthorize(Workspace workspace, ProviderUser admin, Connection existing) {
        String issued = state(workspace, admin);
        webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/slack")
                        .queryParam("state", issued)
                        .queryParam("code", "code")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus()
                .isFound()
                .expectBody(Void.class);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM connection WHERE workspace_id = ? AND kind =" + " 'SLACK'",
                        Long.class,
                        workspace.getId()))
                .containsExactly(existing.getId());
        Connection connection = connectionRepository
                .findById(Objects.requireNonNull(existing.getId()))
                .orElseThrow();
        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(connection.hasCredentials()).isTrue();
        return connection;
    }

    private void awaitBlockedOn(String xid, CompletableFuture<?> waiter) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Objects.requireNonNull(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND"
                                + " NOT granted AND transactionid::text = ?",
                        Long.class,
                        xid))
                == 0) {
            assertThat(waiter)
                    .as("callback finished without waiting for the concurrent install")
                    .isNotDone();
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(20); // NOPMD - proves the callback still waits
        }
    }

    private ProblemDetail jsonCallback(Workspace workspace, ProviderUser caller) {
        return jsonCallback(state(workspace, caller), 409);
    }

    private ProblemDetail jsonCallback(String issued, int status) {
        ProblemDetail problem = webTestClient
                .get()
                .uri(uri -> uri.path("/oauth/callback/slack")
                        .queryParam("state", issued)
                        .queryParam("code", "code")
                        .build())
                .cookie(OAuthBrowserBinding.cookieName(issued), OAuthBrowserBinding.cookieValue(issued))
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();
        assertThat(problem).isNotNull();
        return problem;
    }

    private String state(Workspace workspace, ProviderUser caller) {
        return oauthStateService
                .issue(workspace.getId(), IntegrationKind.SLACK, accountId(caller), register(workspace))
                .value();
    }

    private ProviderUser accountHolder(String prefix) {
        ProviderUser user = persistUser(prefix + "-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identityLinks, user);
        return user;
    }

    private Workspace workspaceOwnedBy(ProviderUser owner, String displayName) {
        String slug = "slack-oauth-" + System.nanoTime();
        return createWorkspace(slug, displayName, slug, AccountType.ORG, owner);
    }

    private Connection removedSlack(Workspace workspace, String removedTeam) {
        Connection connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(removedTeam, null, 90));
        ConnectionFixtures.removeAndKeepData(connection, Instant.now().plus(Duration.ofDays(7)));
        return connectionRepository.save(connection);
    }

    private Connection connectSlack(Workspace workspace, ConnectionState state) {
        return connectSlack(workspace, state, null);
    }

    private Connection connectSlack(Workspace workspace, ConnectionState state, @Nullable Integer retentionDays) {
        Connection connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, null, retentionDays));
        ConnectionFixtures.reachState(connection, state);
        return connectionRepository.save(connection);
    }
}
