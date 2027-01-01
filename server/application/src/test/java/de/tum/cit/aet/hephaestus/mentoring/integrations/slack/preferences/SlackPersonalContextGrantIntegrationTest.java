package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPersonalContextGrants;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackBotTokenRevocationService;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter.SlackAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter.SlackPersonalContextErasureAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackDataEraser;
import de.tum.cit.aet.hephaestus.platform.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.EmptyConversationHistory;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.PersonalContextGrants;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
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

/** The owner's grant of ADR 0161, through the app's routes and the port that the personal holds it with. */
class SlackPersonalContextGrantIntegrationTest extends AbstractWorkspaceIntegrationTest
        implements EmptyConversationHistory {
    private static final AtomicLong TEAMS = new AtomicLong(System.nanoTime() % 1_000_000);

    @Autowired
    private WebTestClient http;

    @Autowired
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
    private PersonalContextGrants grants;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private AccountService accounts;

    @Autowired
    private RestoredPersonalContextGrants recovery;

    @Autowired
    private SlackPersonalContextErasureAdapter export;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private SlackAccountAbsorptionContributor absorption;

    @Autowired
    private SlackDataEraser dataEraser;

    @Autowired
    private SlackPersonalContextService personalContext;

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
        User owner = persistUser("grant-owner-" + System.nanoTime());
        workspace = createWorkspace("grant-" + System.nanoTime(), "Grant", "grant-org", AccountType.ORG, owner);
        User member = persistUser("personal");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        account = accountId(member);
        team = "TGRANT" + TEAMS.incrementAndGet();
        var slack = new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connection = Objects.requireNonNull(connections.saveAndFlush(slack).getId());
        link = link("UOWNER", account);
    }

    @Test
    @WithMentorUser
    void shouldGrantUnderTheCurrentTermsOnceAndLetTheMentorHoldIt() {
        assertThat(granted(put(1).expectStatus().isOk())).isTrue();
        long generation = held();

        put(1).expectStatus().isOk().expectBody(Void.class);

        assertThat(generation).isPositive();
        assertThat(held()).isEqualTo(generation);
    }

    @Test
    @WithMentorUser
    void shouldRequireTheDisplayedInstallationBeforeGrantingAndAlwaysAllowWithdrawal() {
        String first = Objects.requireNonNull(preferencesOfTeam().getFirst().bindingRevision());
        assertThat(first).matches("[0-9a-f]{64}");
        assertThat(preferencesOfTeam().getFirst().bindingRevision()).isEqualTo(first);
        put(1, null).expectStatus().isEqualTo(409);
        assertThat(jdbc.update("""
            UPDATE connection SET credentials_generation=credentials_generation+1 WHERE workspace_id=? AND id=?
            """, workspace.getId(), connection)).isOne();
        put(1, first).expectStatus().isEqualTo(409);
        assertThat(rows()).isZero();

        String next = Objects.requireNonNull(preferencesOfTeam().getFirst().bindingRevision());
        assertThat(next).isNotEqualTo(first);
        put(1, next).expectStatus().isOk();
        delete().expectStatus().isNoContent();
        assertThat(revokedRows()).isOne();
    }

    @Test
    @WithMentorUser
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
        var choice = CompletableFuture.runAsync(
                () -> preferences.updateChannelMessagesAllowed(workspaceId, account, true, revision));
        holder.commitAfter(choice, () -> assertThat(choice).isNotDone());

        assertThatThrownBy(() -> choice.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
        assertThat(consents.blocksIngestion(workspaceId, team, "UOWNER")).isTrue();
    }

    @Test
    @WithMentorUser
    void shouldRefuseStaleTermsAndWriteNothing() {
        put(0).expectStatus().isEqualTo(409).expectBody(Void.class);

        assertThat(rows()).isZero();
    }

    @Test
    @WithMentorUser
    void shouldRefuseAGrantWithoutALinkedSlackAccount() {
        jdbc.update("UPDATE identity SET disabled_at = now() WHERE id = ?", link);

        put(1).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(rows()).isZero();
    }

    @Test
    @WithMentorUser
    void shouldAdvanceTheGenerationWhenTheOwnerRevokesAndGrantsAgain() {
        put(1).expectStatus().isOk().expectBody(Void.class);
        long first = held();

        delete().expectStatus().isNoContent().expectBody(Void.class);
        long revoked = generationOfRow();
        delete().expectStatus().isNoContent().expectBody(Void.class);

        assertThat(hold("UOWNER")).isInstanceOf(Hold.Missing.class);
        assertThat(revoked).isGreaterThan(first);
        assertThat(generationOfRow()).isEqualTo(revoked);
        put(1).expectStatus().isOk().expectBody(Void.class);
        assertThat(held()).isGreaterThan(revoked);
    }

    @Test
    @WithMentorUser
    void shouldNotCarryAGrantToAnotherSlackUserBindingOrTerms() {
        put(1).expectStatus().isOk().expectBody(Void.class);

        assertThat(hold("UOTHER")).isInstanceOf(Hold.Missing.class);
        assertThat(inTransaction(() -> grants.holdActive(account, workspace.getId(), connection + 1, team, "UOWNER")))
                .isInstanceOf(Hold.Missing.class);
        assertThat(inTransaction(() -> grants.holdActive(account, workspace.getId(), connection, "TELSE", "UOWNER")))
                .isInstanceOf(Hold.Missing.class);

        jdbc.update("UPDATE slack.personal_context_grant SET terms_version = 2 WHERE account_id = ?", account);
        assertThat(hold("UOWNER")).isInstanceOf(Hold.Missing.class);
    }

    @Test
    @WithMentorUser
    void shouldMakeARevocationWaitForAReaderAndAReaderSkipARevocation() throws Exception {
        put(1).expectStatus().isOk().expectBody(Void.class);

        var reader = HeldTransaction.holdIn(
                transactions, jdbc, () -> grants.holdActive(account, workspace.getId(), connection, team, "UOWNER"));
        var revocation = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> revokeNow()));
        reader.commitAfter(revocation, () -> assertThat(revocation).isNotDone());
        revocation.get();

        put(1).expectStatus().isOk().expectBody(Void.class);
        var writer = HeldTransaction.holdIn(transactions, jdbc, this::revokeNow);
        var read = CompletableFuture.supplyAsync(() -> hold("UOWNER"));
        writer.commitAfter(read, () -> assertThat(read).isCompletedWithValueMatching(Hold.Busy.class::isInstance));
    }

    @Test
    @WithMentorUser
    void shouldKeepTheGenerationAboveARevocationThatCommitsWhileAGrantWaitsForTheRow() throws Exception {
        put(1).expectStatus().isOk().expectBody(Void.class);
        var locked = new CountDownLatch(1);
        var grantWaits = new CountDownLatch(1);
        var holderPid = new AtomicLong();
        var revokedAs = new AtomicLong();
        var holder = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForObject(
                    "SELECT generation FROM slack.personal_context_grant WHERE account_id = ? FOR UPDATE",
                    Long.class,
                    account);
            holderPid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Long.class)));
            locked.countDown();
            try {
                assertThat(grantWaits.await(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
            revokedAs.set(Objects.requireNonNull(jdbc.queryForObject("""
                UPDATE slack.personal_context_grant
                SET revoked_at = now(), generation = nextval(pg_get_serial_sequence('slack.personal_context_grant', 'id'))
                WHERE account_id = ? RETURNING generation
                """, Long.class, account)));
        }));
        assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();

        // The grant allocates its generation before it waits for the row that the revocation holds.
        String revision =
                preferences.forWorkspace(account, workspace.getWorkspaceSlug()).bindingRevision();
        var grant = CompletableFuture.runAsync(() -> personalContext.grant(workspace.getId(), account, 1, revision));
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    holderPid.get()));
        });
        grantWaits.countDown();
        holder.get(20, TimeUnit.SECONDS);
        grant.get(20, TimeUnit.SECONDS);

        assertThat(held()).isGreaterThan(revokedAs.get());
    }

    @Test
    @WithMentorUser
    void shouldRevokeOnDepartureAndStayRevokedAfterARejoin() {
        put(1).expectStatus().isOk().expectBody(Void.class);

        transactions.executeWithoutResult(status -> memberships.leave(workspace.getId(), account));

        assertThat(revokedRows()).isOne();
        jdbc.update(
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
        assertThat(hold("UOWNER")).isInstanceOf(Hold.Missing.class);
    }

    @Test
    @WithMentorUser
    void shouldRevokeWhenTheOwnerUnlinksThatSlackAccount() {
        put(1).expectStatus().isOk().expectBody(Void.class);

        accounts.unlinkIdentity(account, link);

        assertThat(revokedRows()).isOne();
    }

    @Test
    @WithMentorUser
    void shouldRevokeEveryGrantAgainAfterARestoreAndExportTheRecord() {
        put(1).expectStatus().isOk().expectBody(Void.class);

        assertThat(recovery.revokeAllAgain()).isPositive();

        assertThat(hold("UOWNER")).isInstanceOf(Hold.Missing.class);
        var section = export.sections(account, mapper).getFirst();
        assertThat(section.name()).isEqualTo("slackPersonalContext");
        assertThat(section.value())
                .filteredOn(grant -> grant.path("slackTeamId").asString().equals(team))
                .singleElement()
                .satisfies(grant -> {
                    assertThat(grant.path("termsVersion").asInt()).isEqualTo(1);
                    assertThat(grant.path("revokedAt").isString()).isTrue();
                });
        // The record holds what the person set and no identity of Slack's: no Slack user.
        assertThat(Arrays.stream(SlackPersonalContextErasureAdapter.Grant.class.getRecordComponents())
                        .map(RecordComponent::getName))
                .containsExactly("workspace", "slackTeamId", "termsVersion", "grantedAt", "revokedAt");
    }

    @Test
    @WithMentorUser
    void shouldDeleteTheGrantWithTheAccountOrItsAbsorption() {
        put(1).expectStatus().isOk().expectBody(Void.class);
        // The claimed account holds nothing of this person's Slack data, so only the grant goes.
        transactions.executeWithoutResult(status -> absorption.absorb(Long.MAX_VALUE, account));
        assertThat(rows()).isZero();

        put(1).expectStatus().isOk().expectBody(Void.class);
        export.eraseAccount(account);
        assertThat(rows()).isZero();
    }

    @Test
    @WithMentorUser
    void shouldShowAndChangeOnlyTheCallersOwnGrant() {
        User other = persistUser("grant-other-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long otherAccount = accountId(other);
        link("UOTHERMEMBER", otherAccount);
        personalContext.grant(
                workspace.getId(),
                otherAccount,
                1,
                preferences
                        .forWorkspace(otherAccount, workspace.getWorkspaceSlug())
                        .bindingRevision());

        delete().expectStatus().isNoContent().expectBody(Void.class);
        var own = Objects.requireNonNull(http.get()
                .uri("/user/slack/preferences")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(SlackUserPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(own.workspaces())
                .filteredOn(entry -> entry.slackTeamId().equals(team))
                .singleElement()
                .satisfies(
                        entry -> assertThat(entry.personalContext().granted()).isFalse());
        assertThat(jdbc.queryForObject(
                        "SELECT revoked_at IS NULL FROM slack.personal_context_grant WHERE account_id = ? AND"
                                + " workspace_id = ?",
                        Boolean.class,
                        otherAccount,
                        workspace.getId()))
                .isTrue();
    }

    @Test
    @WithMentorUser
    void shouldDeleteTheGrantWhenSlackIsDisconnected() {
        put(1).expectStatus().isOk().expectBody(Void.class);

        transactions.executeWithoutResult(status -> dataEraser.eraseWorkspace(workspace.getId()));

        assertThat(rows()).isZero();
    }

    @Test
    @WithMentorUser
    void shouldDeleteTheGrantWhenTheAppIsRemovedFromSlack() {
        put(1).expectStatus().isOk().expectBody(Void.class);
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
        put(1).expectStatus().isOk().expectBody(Void.class);
        long choice = held();
        transactions.executeWithoutResult(tx -> events.publishEvent(event));
        assertThat(held()).isEqualTo(choice);
    }

    @Test
    @WithMentorUser
    void shouldExpireAReadyExportWhenTheGrantItHoldsIsDeletedOrRevoked() {
        put(1).expectStatus().isOk().expectBody(Void.class);
        long revoked = readyExport();
        delete().expectStatus().isNoContent().expectBody(Void.class);
        assertThat(exportStatus(revoked)).isEqualTo(AccountExport.Status.EXPIRED);

        put(1).expectStatus().isOk().expectBody(Void.class);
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

        assertThatThrownBy(SlackPersonalContextController::owner)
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
            assertThat(SlackPersonalContextController.owner()).isEqualTo(account);
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(rows()).isZero();
    }

    @Test
    @WithMentorUser
    void shouldRefuseAnInstalledClientOnBothRoutesAndLeaveTheGrantAsItIs() {
        String installed = "mock-jwt-installed-" + account;

        sendAs(installed, "PUT", Map.of("termsVersion", 1))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(rows()).isZero();

        put(1).expectStatus().isOk().expectBody(Void.class);
        long generation = held();
        sendAs(installed, "DELETE", null).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(held()).isEqualTo(generation);
        assertThat(revokedRows()).isZero();
    }

    /** The routes read the caller's own membership, so an instance admin gets the answer of any other non-member. */
    @Test
    void shouldAnswerAnInstanceAdminWhoIsNoMemberLikeAnyNonMemberOnBothRoutesAndWriteNothing() {
        User outsider = persistUser("grant-outsider-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, outsider);
        long outsiderAccount = accountId(outsider);
        link("UOUTSIDER", outsiderAccount);
        String admin = "mock-jwt-admin-" + outsiderAccount;
        String nonMember = "mock-jwt-member-" + outsiderAccount;

        assertThat(notFound(admin, "PUT", Map.of("termsVersion", 1)))
                .isEqualTo(notFound(nonMember, "PUT", Map.of("termsVersion", 1)));
        assertThat(notFound(admin, "DELETE", null)).isEqualTo(notFound(nonMember, "DELETE", null));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM slack.personal_context_grant", Long.class))
                .isZero();
    }

    @Test
    void shouldRefuseAnAccountThatIsNoMemberAndWriteNothing() {
        User outsider = persistUser("grant-outsider-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, outsider);
        long outsiderAccount = accountId(outsider);
        link("UOUTSIDER", outsiderAccount);

        assertThatThrownBy(() -> personalContext.grant(workspace.getId(), outsiderAccount, 1, null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM slack.personal_context_grant", Long.class))
                .isZero();
    }

    /** The turn-off of a person without a grant is a no-op, also when another member of the workspace holds one. */
    @Test
    @WithMentorUser
    void shouldNotChangeAnotherMembersGrantWhenTheCallerHoldsNone() {
        User other = persistUser("grant-other-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long otherAccount = accountId(other);
        link("UOTHERMEMBER", otherAccount);
        personalContext.grant(
                workspace.getId(),
                otherAccount,
                1,
                preferences
                        .forWorkspace(otherAccount, workspace.getWorkspaceSlug())
                        .bindingRevision());
        var before = jdbc.queryForMap(
                "SELECT generation, granted_at, revoked_at FROM slack.personal_context_grant"
                        + " WHERE account_id = ? AND workspace_id = ?",
                otherAccount,
                workspace.getId());

        delete().expectStatus().isNoContent().expectBody(Void.class);

        assertThat(rows()).isZero();
        assertThat(jdbc.queryForMap(
                        "SELECT generation, granted_at, revoked_at FROM slack.personal_context_grant"
                                + " WHERE account_id = ? AND workspace_id = ?",
                        otherAccount,
                        workspace.getId()))
                .isEqualTo(before);
        assertThat(before.get("revoked_at")).isNull();
        var theirs = inTransaction(
                () -> grants.holdActive(otherAccount, workspace.getId(), connection, team, "UOTHERMEMBER"));
        assertThat(theirs)
                .isEqualTo(new Hold.Held<>(((Number) Objects.requireNonNull(before.get("generation"))).longValue()));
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
                .satisfies(
                        entry -> assertThat(entry.personalContext().granted()).isTrue());
    }

    @Test
    @WithMentorUser
    void shouldRevokeWhileSlackIsNotActiveForTheWorkspace() {
        put(1).expectStatus().isOk().expectBody(Void.class);
        long granted = held();
        var ended = connections.findById(connection).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        delete().expectStatus().isNoContent().expectBody(Void.class);

        assertThat(revokedRows()).isOne();
        assertThat(generationOfRow()).isGreaterThan(granted);
        assertThat(hold("UOWNER")).isInstanceOf(Hold.Missing.class);
    }

    @Test
    @WithMentorUser
    void shouldAnswerNotFoundAndWriteNothingWhileSlackIsNotActiveForTheWorkspace() {
        var ended = connections.findById(connection).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);

        put(1).expectStatus().isNotFound().expectBody(Void.class);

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
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(owner).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderTeamId(team);
        identity.setProviderUserKey(slackUserId);
        return Objects.requireNonNull(identities.saveAndFlush(identity).getId());
    }

    private List<WorkspaceSlackPreferencesDTO> preferencesOfTeam() {
        var all = Objects.requireNonNull(http.get()
                .uri("/user/slack/preferences")
                .headers(TestAuthUtils.withCurrentUser())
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

    private WebTestClient.ResponseSpec put(int terms) {
        String revision = preferencesOfTeam().stream()
                .findFirst()
                .map(WorkspaceSlackPreferencesDTO::bindingRevision)
                .orElse(null);
        return put(terms, revision);
    }

    private WebTestClient.ResponseSpec put(int terms, @Nullable String revision) {
        return http.put()
                .uri("/workspaces/{slug}/slack/me/personal-context", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(
                        revision == null
                                ? Map.of("termsVersion", terms)
                                : Map.of("termsVersion", terms, "bindingRevision", revision))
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
                .uri("/workspaces/{slug}/slack/me/personal-context", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token));
        return (body == null ? request : request.bodyValue(body)).exchange();
    }

    private WebTestClient.ResponseSpec delete() {
        return http.delete()
                .uri("/workspaces/{slug}/slack/me/personal-context", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private static boolean granted(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectBody(WorkspaceSlackPreferencesDTO.class)
                        .returnResult()
                        .getResponseBody())
                .personalContext()
                .granted();
    }

    private Hold<Long> hold(String slackUserId) {
        return inTransaction(() -> grants.holdActive(account, workspace.getId(), connection, team, slackUserId));
    }

    private long held() {
        if (hold("UOWNER") instanceof Hold.Held<Long>(Long generation)) return generation;
        throw new AssertionError("No active grant");
    }

    private Hold<Long> inTransaction(Supplier<Hold<Long>> read) {
        return Objects.requireNonNull(transactions.execute(status -> read.get()));
    }

    private void revokeNow() {
        jdbc.update(
                "UPDATE slack.personal_context_grant SET revoked_at = now() WHERE account_id = ? AND workspace_id = ?",
                account,
                workspace.getId());
    }

    private long rows() {
        return count("SELECT count(*) FROM slack.personal_context_grant WHERE account_id = ? AND workspace_id = ?");
    }

    private long revokedRows() {
        return count("SELECT count(*) FROM slack.personal_context_grant WHERE account_id = ? AND workspace_id = ? AND"
                + " revoked_at IS NOT NULL");
    }

    private long generationOfRow() {
        return count("SELECT generation FROM slack.personal_context_grant WHERE account_id = ? AND workspace_id = ?");
    }

    private long count(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, account, workspace.getId()));
    }
}
