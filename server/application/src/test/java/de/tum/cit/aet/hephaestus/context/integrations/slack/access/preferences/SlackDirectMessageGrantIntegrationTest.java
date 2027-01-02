package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter.SlackAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter.SlackDirectMessageErasureAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PersonalFeedback;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.profile.Profiles;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** A person chooses who can start a direct message on the displayed Slack connection. */
class SlackDirectMessageGrantIntegrationTest extends AbstractWorkspaceIntegrationTest
        implements EmptyConversationHistory {
    private static final AtomicLong TEAMS = new AtomicLong(System.nanoTime() % 1_000_000);

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SlackDirectMessageGrants grants;

    @Autowired
    private PersonalFeedback.Delivery delivery;

    @Autowired
    private Profiles profiles;

    @Autowired
    private WorkspaceAddress addresses;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private SlackDirectMessageErasureAdapter export;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private SlackAccountAbsorptionContributor absorption;

    @Autowired
    private SlackDataEraser dataEraser;

    @Autowired
    private SlackDirectMessageService directMessage;

    @Autowired
    private SlackBotTokenRevocationService botTokenRevocation;

    @Autowired
    private SlackOAuthClient slackOAuthClient;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private SlackUserPreferencesService preferences;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private ExportGenerationWorker exporter;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private SlackParticipantConsentRepository consents;

    private Workspace workspace;
    private long account;
    private long connection;
    private long link;
    private String team;

    @BeforeEach
    void connect() {
        ProviderUser owner = persistUser("grant-owner-" + System.nanoTime());
        workspace = createWorkspace("grant-" + System.nanoTime(), "Grant", "grant-org", AccountType.ORG, owner);
        ProviderUser member = persistUser("personal");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, member);
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        account = accountId(member);
        team = "TGRANT" + TEAMS.incrementAndGet();
        var slack =
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig(team, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connection = Objects.requireNonNull(connections.saveAndFlush(slack).getId());
        link = link("UOWNER", account);
    }

    @Test
    void shouldQueueTheConfirmedReviewOnceOnlyWhileTheOwnerWantsDirectMessages() {
        var receipt = UUID.randomUUID();
        var now = Instant.now();
        long item = pullRequest();
        String firstMessages = """
                SELECT count(*) FROM agent_action
                WHERE subject_account_id=? AND workspace_id=? AND kind='INTEGRATION'
                    AND payload->'source'->>'action'='slack.direct'
                    AND payload->'target'->>'subject'='UOWNER'
                """;
        delivery.startMessage(workspace.getId(), account, receipt, item, now);
        assertThat(count(firstMessages)).isZero();

        directMessage.grant(
                workspace.getId(),
                account,
                preferences.forWorkspace(account, workspace.getWorkspaceSlug()).bindingRevision());
        delivery.startMessage(workspace.getId(), account, receipt, item, now);
        delivery.startMessage(workspace.getId(), account, receipt, item, now);
        assertThat(count(firstMessages)).isOne();

        directMessage.revoke(workspace.getId(), account);
        delivery.startMessage(workspace.getId(), account, UUID.randomUUID(), item, now);
        assertThat(count(firstMessages)).isOne();
    }

    /** An owner of the Slack workspace can export the message, perhaps without access to the repository. */
    @Test
    void shouldSendOnlyTheFixedTextWhenThePersonHasAGoalAndANote() {
        profiles.saveGoalFromSession(workspace.getId(), account, null, "goal", "Learn to handle errors", "active");
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO own_note(id,account_id,text,revision) VALUES (?,?,?,1)",
                        UUID.randomUUID(),
                        account,
                        "I lead the payments work");
        directMessage.grant(
                workspace.getId(),
                account,
                preferences.forWorkspace(account, workspace.getWorkspaceSlug()).bindingRevision());
        var receipt = UUID.randomUUID();
        delivery.startMessage(workspace.getId(), account, receipt, pullRequest(), Instant.now());
        assertThat(jdbc.queryForObject("""
                SELECT payload->'target'->>'text' FROM agent_action
                WHERE subject_account_id=? AND workspace_id=? AND payload->'source'->>'action'='slack.direct'
                """, String.class, account, workspace.getId()))
                .isEqualTo("I have feedback for you on a pull request. Read it in Hephaestus: "
                        + addresses.of(workspace.getWorkspaceSlug()) + "/conversation?entry=" + receipt);
    }

    private long pullRequest() {
        return Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO item(workspace_id,kind,server_id,source_tool,native_id)
                SELECT ?, 'github.pull_request', min(id), 'GITHUB', ? FROM integration_server WHERE type='GITHUB'
                RETURNING id
                """, Long.class, workspace.getId(), Long.toString(TEAMS.incrementAndGet())));
    }

    @Test
    void shouldBeOffUntilTheOwnerGrantsAndSaveTheChoiceOnce() {
        assertThat(hold("UOWNER")).isFalse();
        assertThat(granted(put().expectStatus().isOk())).isTrue();
        assertThat(hold("UOWNER")).isTrue();
        put().expectStatus().isOk();
        assertThat(rows()).isOne();
    }

    @Test
    void shouldRequireTheDisplayedInstallationBeforeGrantingAndAlwaysAllowWithdrawal() {
        String first = Objects.requireNonNull(preferencesOfTeam().getFirst().bindingRevision());
        assertThat(first).matches("[0-9a-f]{64}");
        assertThat(preferencesOfTeam().getFirst().bindingRevision()).isEqualTo(first);
        put(null).expectStatus().isBadRequest();
        assertThat(jdbc.update("""
            UPDATE connection SET credentials_generation=credentials_generation+1 WHERE workspace_id=? AND id=?
            """, workspace.getId(), connection)).isOne();
        put(first).expectStatus().isEqualTo(409);
        assertThat(rows()).isZero();

        String next = Objects.requireNonNull(preferencesOfTeam().getFirst().bindingRevision());
        assertThat(next).isNotEqualTo(first);
        put(next).expectStatus().isOk();
        delete().expectStatus().isNoContent();
        assertThat(rows()).isZero();
    }

    @Test
    void shouldLetTheNativeIdentityHolderLockTheAccountAndRollBackAnOptInAfterUnlink() throws Exception {
        long workspaceId = workspace.getId();
        assertThat(consents.decide(
                        workspaceId, team, "UOWNER", true, Instant.now().minusSeconds(1)))
                .isOne();
        String revision = Objects.requireNonNull(
                preferences.forWorkspace(account, workspace.getWorkspaceSlug()).bindingRevision());
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow();
        var subject = new PersonIdentity(Objects.requireNonNull(provider.getId()), "UOWNER", team);

        // Take the locks of an erasure without erasing any data. The opt-in must wait without holding the account.
        var holder = HeldTransaction.holdIn(transactions, jdbc, () -> removals.holdForErasure(List.of(subject)), () -> {
            assertThat(jdbc.queryForObject(
                            "SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE NOWAIT", Long.class, account))
                    .isEqualTo(account);
            assertThat(jdbc.update("UPDATE identity SET disabled_at = now() WHERE id = ?", link))
                    .isOne();
        });
        var choice = CompletableFuture.runAsync(OrganizationJobs.capture(
                () -> preferences.updateChannelMessagesAllowed(workspaceId, account, true, revision)));
        holder.commitAfter(choice, () -> assertThat(choice).isNotDone());

        assertThatThrownBy(() -> choice.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
        assertThat(consents.blocksIngestion(workspaceId, team, "UOWNER")).isTrue();
    }

    @Test
    void shouldRefuseMalformedBindingRevisions() {
        put("not-a-revision").expectStatus().isBadRequest();
        put("0".repeat(65)).expectStatus().isBadRequest();
        assertThat(rows()).isZero();
    }

    @Test
    void shouldRefuseAGrantWithoutALinkedSlackAccount() {
        jdbc.update("UPDATE identity SET disabled_at = now() WHERE id = ?", link);

        put().expectStatus().isNotFound().expectBody(Void.class);

        assertThat(rows()).isZero();
    }

    @Test
    void shouldAllowThePersonToTurnTheSwitchOffAndOnAgain() {
        put().expectStatus().isOk();
        delete().expectStatus().isNoContent();
        delete().expectStatus().isNoContent();
        assertThat(rows()).isZero();
        put().expectStatus().isOk();
        assertThat(hold("UOWNER")).isTrue();
    }

    @Test
    void shouldExposeTheGrantOnlyToItsWorkspaceOrItsAccount() {
        directMessage.grant(
                workspace.getId(),
                account,
                preferences.forWorkspace(account, workspace.getWorkspaceSlug()).bindingRevision());
        assertThat(workspaceGrants()).isOne();
        assertThat(grantedAt(account)).isNotNull();

        String scope = " FROM slack.direct_message_grant WHERE workspace_id=? AND account_id=?";
        for (Runnable bind : List.<Runnable>of(
                () -> {}, () -> owners.ofWorkspaceJob(workspace.getId() + 1), () -> owners.ofJob(account + 1))) {
            transactions.executeWithoutResult(status -> {
                bind.run();
                assertThat(jdbc.queryForObject("SELECT count(*)" + scope, Long.class, workspace.getId(), account))
                        .isZero();
                assertThat(jdbc.update("DELETE" + scope, workspace.getId(), account))
                        .isZero();
            });
        }
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            assertThat(jdbc.update(
                            "UPDATE slack.direct_message_grant SET granted_at=now() WHERE workspace_id=? AND account_id=?",
                            workspace.getId(),
                            account))
                    .isZero();
            assertThat(jdbc.update("DELETE" + scope, workspace.getId(), account))
                    .isOne();
        });
        assertThat(workspaceGrants()).isZero();
    }

    @Test
    void shouldNotCarryAGrantToAnotherSlackUserOrConnection() {
        put().expectStatus().isOk();
        assertThat(hold("UOTHER")).isFalse();
        assertThat(grants.hold(workspace.getId(), account, connection + 1, "UOWNER"))
                .isFalse();
    }

    @Test
    void shouldMakeARevocationWaitForAReaderAndAReaderSkipARevocation() throws Exception {
        put().expectStatus().isOk().expectBody(Void.class);

        var reader = HeldTransaction.holdIn(
                transactions, jdbc, () -> grants.hold(workspace.getId(), account, connection, "UOWNER"));
        var revocation = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> revokeNow())));
        reader.commitAfter(revocation, () -> assertThat(revocation).isNotDone());
        revocation.get();

        put().expectStatus().isOk().expectBody(Void.class);
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::revokeNow);
        var read = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> hold("UOWNER")));
        writer.commitAfter(read, () -> assertThat(read).isCompletedWithValue(false));
    }

    @Test
    void shouldStillBeOffWhenTheLastChangeWasAWithdrawal() {
        put().expectStatus().isOk();
        delete().expectStatus().isNoContent();
        assertThat(hold("UOWNER")).isFalse();
    }

    @Test
    void shouldRevokeOnDepartureAndStayRevokedAfterARejoin() {
        put().expectStatus().isOk().expectBody(Void.class);

        OrganizationJobs.workspace(workspace.getId())
                .run(() -> transactions.executeWithoutResult(status -> memberships.leave(workspace.getId(), account)));

        assertThat(rows()).isZero();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> jdbc.update(
                        "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                        workspace.getId(),
                        account));
        assertThat(hold("UOWNER")).isFalse();
    }

    @Test
    void shouldRevokeWhenTheOwnerUnlinksThatSlackAccount() {
        put().expectStatus().isOk().expectBody(Void.class);

        ProviderUser other = persistUser("grant-neighbor-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long neighbor = accountId(other);
        link("UNEIGHBOR", neighbor);
        directMessage.grant(
                workspace.getId(),
                neighbor,
                preferences.forWorkspace(neighbor, workspace.getWorkspaceSlug()).bindingRevision());
        var neighborGrant = grants.find(workspace.getId(), neighbor).orElseThrow();

        var second = createWorkspace("second-" + System.nanoTime(), "Second", "second-org", AccountType.ORG, other);
        memberships.createMembership(second, account, Membership.WorkspaceRole.MEMBER);
        String otherTeam = "TGRANT" + TEAMS.incrementAndGet();
        var slack = ConnectionFixtures.slack(second.getId(), new SlackConfig(otherTeam, "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connections.saveAndFlush(slack);
        link("UELSEWHERE", account, otherTeam);
        directMessage.grant(
                second.getId(),
                account,
                preferences.forWorkspace(account, second.getWorkspaceSlug()).bindingRevision());
        var otherGrant = grants.find(second.getId(), account).orElseThrow();

        for (var expected : List.of(HttpStatus.NO_CONTENT, HttpStatus.NOT_FOUND)) {
            http.delete()
                    .uri("/user/identities/{id}", link)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(expected);
            assertThat(rows()).isZero();
            assertThat(grants.find(workspace.getId(), neighbor)).contains(neighborGrant);
            assertThat(grants.find(second.getId(), account)).contains(otherGrant);
        }

        delivery.startMessage(workspace.getId(), account, UUID.randomUUID(), pullRequest(), Instant.now());
        assertThat(count("""
                SELECT count(*) FROM agent_action
                WHERE subject_account_id=? AND workspace_id=? AND kind='INTEGRATION'
                  AND payload->'source'->>'action'='slack.direct'
                """)).isZero();
    }

    @Test
    void shouldExportOnlyTheWorkspaceAndTheTimeOfPermission() {
        put().expectStatus().isOk();
        var section = export.sections(account, mapper).getFirst();
        assertThat(section.name()).isEqualTo("slackDirectMessages");
        assertThat(section.value())
                .singleElement()
                .satisfies(grant -> assertThat(grant.has("grantedAt")).isTrue());
        assertThat(Arrays.stream(SlackDirectMessageErasureAdapter.Grant.class.getRecordComponents())
                        .map(RecordComponent::getName))
                .containsExactly("workspace", "grantedAt");
    }

    @Test
    void shouldDeleteTheGrantWithTheAccountOrItsAbsorption() {
        put().expectStatus().isOk().expectBody(Void.class);
        // The claimed account holds nothing of this person's Slack data, so only the grant goes.
        transactions.executeWithoutResult(status -> absorption.absorb(Long.MAX_VALUE, account));
        assertThat(rows()).isZero();

        put().expectStatus().isOk().expectBody(Void.class);
        export.eraseAccount(account);
        assertThat(rows()).isZero();
    }

    @Test
    void shouldShowAndChangeOnlyTheCallersOwnGrant() {
        ProviderUser other = persistUser("grant-other-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long otherAccount = accountId(other);
        link("UOTHERMEMBER", otherAccount);
        directMessage.grant(
                workspace.getId(),
                otherAccount,
                preferences
                        .forWorkspace(otherAccount, workspace.getWorkspaceSlug())
                        .bindingRevision());

        delete().expectStatus().isNoContent().expectBody(Void.class);
        var own = Objects.requireNonNull(http.get()
                .uri("/user/slack/preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(SlackUserPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(own.workspaces())
                .filteredOn(entry -> entry.slackTeamId().equals(team))
                .singleElement()
                .satisfies(entry -> assertThat(entry.directMessagesAllowed()).isFalse());
        assertThat(grantedAt(otherAccount)).isNotNull();
    }

    @Test
    void shouldDeleteTheGrantWhenSlackIsDisconnected() {
        put().expectStatus().isOk().expectBody(Void.class);

        transactions.executeWithoutResult(status -> dataEraser.eraseWorkspace(workspace.getId()));

        assertThat(rows()).isZero();
    }

    @Test
    void shouldDeleteTheGrantWhenTheAppIsRemovedFromSlack() {
        put().expectStatus().isOk().expectBody(Void.class);
        var connected = connections.findById(connection).orElseThrow();
        connected.setCredentials(new BearerToken("xoxb-stored", null), credentialConverter);
        connections.saveAndFlush(connected);
        when(slackOAuthClient.check(any(), any()))
                .thenReturn(new SlackOAuthClient.TokenCheck(SlackTokenAnswer.ENDED, "account_inactive"));

        botTokenRevocation.onUninstall(
                new Event("slack", "removal", workspace.getId(), Instant.EPOCH, "", null, null),
                team,
                "app_uninstalled",
                "EvGrant" + connection,
                EventSteps.untracked());
        reset(slackOAuthClient);

        assertThat(rows()).isZero();
        var ended = connections.findById(connection).orElseThrow();
        var event = new ConnectionLifecycleEvent.Deactivated(
                connection, workspace.getId(), IntegrationKind.SLACK, ended.getLifecycleGeneration(), true);
        transactions.executeWithoutResult(tx -> events.publishEvent(event));
        assertThat(rows()).isZero();
        ConnectionFixtures.reachState(ended, ConnectionState.ACTIVE);
        ended.setCredentials(new BearerToken("xoxb-reconnected", null), credentialConverter);
        connections.saveAndFlush(ended);
        put().expectStatus().isOk().expectBody(Void.class);
        assertThat(hold("UOWNER")).isTrue();
        transactions.executeWithoutResult(tx -> events.publishEvent(event));
        assertThat(hold("UOWNER")).isTrue();
    }

    @Test
    void shouldExpireAReadyExportWhenTheGrantItHoldsIsDeletedOrRevoked() {
        put().expectStatus().isOk().expectBody(Void.class);
        long revoked = readyExport();
        delete().expectStatus().isNoContent().expectBody(Void.class);
        assertThat(exportStatus(revoked)).isEqualTo(AccountExport.Status.EXPIRED);

        put().expectStatus().isOk().expectBody(Void.class);
        long erased = readyExport();
        transactions.executeWithoutResult(status -> dataEraser.eraseWorkspace(workspace.getId()));
        assertThat(exportStatus(erased)).isEqualTo(AccountExport.Status.EXPIRED);
    }

    @Test
    void shouldRefuseAnInstalledClientBeforeAnythingIsWritten() {
        var installed = Jwt.withTokenValue("installed-client")
                .header("alg", "none")
                .subject(Long.toString(account))
                .claim("sid", UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.setContext(new SecurityContextImpl(new JwtAuthenticationToken(installed)));

        assertThatThrownBy(SlackDirectMessageController::owner)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        var browser = Jwt.withTokenValue("browser")
                .header("alg", "none")
                .subject(Long.toString(account))
                .claim("jti", UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.setContext(new SecurityContextImpl(new JwtAuthenticationToken(browser)));
        try {
            assertThat(SlackDirectMessageController.owner()).isEqualTo(account);
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(rows()).isZero();
    }

    @Test
    void shouldRefuseAnInstalledClientOnBothRoutesAndLeaveTheGrantAsItIs() {
        String installed = "mock-jwt-installed-" + account;

        sendAs(installed, "PUT", Map.of("bindingRevision", "0".repeat(64)))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(rows()).isZero();

        put().expectStatus().isOk().expectBody(Void.class);
        assertThat(hold("UOWNER")).isTrue();
        sendAs(installed, "DELETE", null).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(hold("UOWNER")).isTrue();
        assertThat(rows()).isOne();
    }

    /** The routes read the caller's own membership, so an instance admin gets the answer of any other non-member. */
    @Test
    void shouldAnswerAnInstanceAdminWhoIsNoMemberLikeAnyNonMemberOnBothRoutesAndWriteNothing() {
        ProviderUser outsider = persistUser("grant-outsider-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, outsider);
        long outsiderAccount = accountId(outsider);
        link("UOUTSIDER", outsiderAccount);
        String admin = "mock-jwt-admin-" + outsiderAccount;
        String nonMember = "mock-jwt-member-" + outsiderAccount;

        assertThat(notFound(admin, "PUT", Map.of("bindingRevision", "0".repeat(64))))
                .isEqualTo(notFound(nonMember, "PUT", Map.of("bindingRevision", "0".repeat(64))));
        assertThat(notFound(admin, "DELETE", null)).isEqualTo(notFound(nonMember, "DELETE", null));

        assertThat(workspaceGrants()).isZero();
    }

    @Test
    void shouldRefuseAnAccountThatIsNoMemberAndWriteNothing() {
        ProviderUser outsider = persistUser("grant-outsider-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, outsider);
        long outsiderAccount = accountId(outsider);
        link("UOUTSIDER", outsiderAccount);

        assertThatThrownBy(() -> directMessage.grant(workspace.getId(), outsiderAccount, null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        assertThat(workspaceGrants()).isZero();
    }

    /** The turn-off of a person without a grant is a no-op, also when another member of the workspace holds one. */
    @Test
    void shouldNotChangeAnotherMembersGrantWhenTheCallerHoldsNone() {
        ProviderUser other = persistUser("grant-other-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long otherAccount = accountId(other);
        link("UOTHERMEMBER", otherAccount);
        directMessage.grant(
                workspace.getId(),
                otherAccount,
                preferences
                        .forWorkspace(otherAccount, workspace.getWorkspaceSlug())
                        .bindingRevision());
        var before = grantedAt(otherAccount);

        delete().expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows()).isZero();
        assertThat(grantedAt(otherAccount)).isEqualTo(before);
        assertThat(grants.hold(workspace.getId(), otherAccount, connection, "UOTHERMEMBER"))
                .isTrue();
        var listed = Objects.requireNonNull(http.get()
                        .uri("/user/slack/preferences")
                        .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + otherAccount))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(SlackUserPreferencesDTO.class)
                        .returnResult()
                        .getResponseBody())
                .workspaces()
                .stream()
                .filter(entry -> entry.slackTeamId().equals(team))
                .toList();
        assertThat(listed)
                .singleElement()
                .satisfies(entry -> assertThat(entry.directMessagesAllowed()).isTrue());
    }

    @Test
    void shouldRevokeWhileSlackIsNotActiveForTheWorkspace() {
        put().expectStatus().isOk().expectBody(Void.class);
        var ended = connections.findById(connection).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        delete().expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows()).isZero();
        assertThat(hold("UOWNER")).isFalse();
    }

    @Test
    void shouldAnswerNotFoundAndWriteNothingWhileSlackIsNotActiveForTheWorkspace() {
        var ended = connections.findById(connection).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        put().expectStatus().isNotFound().expectBody(Void.class);

        assertThat(rows()).isZero();
    }

    private long readyExport() {
        long id = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return exports.save(new AccountExport(account)).getId();
        }));
        exporter.generate(id, account);
        assertThat(exportStatus(id)).isEqualTo(AccountExport.Status.READY);
        return id;
    }

    private AccountExport.Status exportStatus(long id) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return exports.findById(id).orElseThrow().getStatus();
        }));
    }

    private long link(String slackUserId, long owner) {
        return link(slackUserId, owner, team);
    }

    private long link(String slackUserId, long owner, String slackTeam) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(owner).orElseThrow());
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderTeamId(slackTeam);
        identity.setProviderUserKey(slackUserId);
        return Objects.requireNonNull(identities.saveAndFlush(identity).getId());
    }

    private List<WorkspaceSlackPreferencesDTO> preferencesOfTeam() {
        var all = Objects.requireNonNull(http.get()
                .uri("/user/slack/preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(SlackUserPreferencesDTO.class)
                .returnResult()
                .getResponseBody());
        return all.workspaces().stream()
                .filter(entry -> entry.slackTeamId().equals(team))
                .toList();
    }

    private WebTestClient.ResponseSpec put() {
        String revision = preferencesOfTeam().stream()
                .findFirst()
                .map(WorkspaceSlackPreferencesDTO::bindingRevision)
                .orElse(null);
        return put(revision == null ? "0".repeat(64) : revision);
    }

    private WebTestClient.ResponseSpec put(@Nullable String revision) {
        return http.put()
                .uri("/workspaces/{slug}/slack/me/direct-messages", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(revision == null ? Map.of() : Map.of("bindingRevision", revision))
                .exchange();
    }

    /** The 404 problem body, without the reference that names the one request. */
    private Map<String, Object> notFound(String token, String method, @Nullable Object body) {
        var answer = new TreeMap<>(Objects.requireNonNull(sendAs(token, method, body)
                .expectStatus()
                .isNotFound()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody()));
        answer.remove(RequestReference.PROPERTY);
        return answer;
    }

    private WebTestClient.ResponseSpec sendAs(String token, String method, @Nullable Object body) {
        var request = http.method(HttpMethod.valueOf(method))
                .uri("/workspaces/{slug}/slack/me/direct-messages", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token));
        return (body == null ? request : request.bodyValue(body)).exchange();
    }

    private WebTestClient.ResponseSpec delete() {
        return http.delete()
                .uri("/workspaces/{slug}/slack/me/direct-messages", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private static boolean granted(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectBody(WorkspaceSlackPreferencesDTO.class)
                        .returnResult()
                        .getResponseBody())
                .directMessagesAllowed();
    }

    private boolean hold(String user) {
        return grants.hold(workspace.getId(), account, connection, user);
    }

    private void revokeNow() {
        owners.ofWorkspaceJob(workspace.getId());
        jdbc.update(
                "DELETE FROM slack.direct_message_grant WHERE account_id = ? AND workspace_id = ?",
                account,
                workspace.getId());
    }

    private long rows() {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            return count("SELECT count(*) FROM slack.direct_message_grant WHERE account_id = ? AND workspace_id = ?");
        }));
    }

    private long workspaceGrants() {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkspaceJob(workspace.getId());
            return jdbc.queryForObject(
                    "SELECT count(*) FROM slack.direct_message_grant WHERE workspace_id=?",
                    Long.class,
                    workspace.getId());
        }));
    }

    private Instant grantedAt(long member) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(member);
            return jdbc.queryForObject(
                    "SELECT granted_at FROM slack.direct_message_grant WHERE workspace_id=? AND account_id=?",
                    (row, index) -> row.getTimestamp(1).toInstant(),
                    workspace.getId(),
                    member);
        }));
    }

    private long count(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, account, workspace.getId()));
    }
}
