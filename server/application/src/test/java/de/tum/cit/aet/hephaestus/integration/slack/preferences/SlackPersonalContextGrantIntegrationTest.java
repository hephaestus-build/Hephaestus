package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.AccountService;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.core.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.core.authority.spi.PersonalContextGrants;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredPersonalContextGrants;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.slack.adapter.SlackAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.integration.slack.retention.SlackWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The owner's grant of ADR 0161, through the app's routes and the port that the mentor holds it with. */
@TestPropertySource(
        properties = {
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.integration.slack.signing-secret=test-signing-secret",
        })
class SlackPersonalContextGrantIntegrationTest extends AbstractWorkspaceIntegrationTest {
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
    private AccountPersonalContextExport export;

    @Autowired
    private SlackAccountAbsorptionContributor absorption;

    @Autowired
    private SlackWorkspaceContentEraser contentEraser;

    @Autowired
    private SlackUserPreferencesService preferences;

    private Workspace workspace;
    private long account;
    private long connection;
    private long link;
    private String team;

    @BeforeEach
    void connect() {
        User owner = persistUser("grant-owner-" + System.nanoTime());
        workspace = createWorkspace("grant-" + System.nanoTime(), "Grant", "grant-org", AccountType.ORG, owner);
        User member = persistUser("mentor");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        account = accountId(member);
        team = "TGRANT" + TEAMS.incrementAndGet();
        var slack = new Connection(
                workspace,
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "UHEPHAESTUS", null, "Slack", null, Set.of()));
        ConnectionFixtures.reachState(slack, IntegrationState.ACTIVE);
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

        assertThat(granted(delete().expectStatus().isOk())).isFalse();
        long revoked = generationOfRow();
        delete().expectStatus().isOk().expectBody(Void.class);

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

        jdbc.update("UPDATE slack_personal_context_grant SET terms_version = 2 WHERE account_id = ?", account);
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
        assertThat(export.grants(account))
                .filteredOn(grant -> grant.slackTeamId().equals(team))
                .singleElement()
                .satisfies(grant -> {
                    assertThat(grant.termsVersion()).isEqualTo(1);
                    assertThat(grant.revokedAt()).isNotNull();
                });
    }

    @Test
    @WithMentorUser
    void shouldDeleteTheGrantWithTheAccountOrItsAbsorption() {
        put(1).expectStatus().isOk().expectBody(Void.class);
        // The claimed account holds nothing of this person's Slack data, so only the grant goes.
        transactions.executeWithoutResult(status -> absorption.absorb(Long.MAX_VALUE, account));
        assertThat(rows()).isZero();

        put(1).expectStatus().isOk().expectBody(Void.class);
        ((AccountErasureContributor) export).eraseAccount(account);
        assertThat(rows()).isZero();
    }

    @Test
    @WithMentorUser
    void shouldShowAndChangeOnlyTheCallersOwnGrant() {
        User other = persistUser("grant-other-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long otherAccount = accountId(other);
        link("UOTHERMEMBER", otherAccount);
        preferences.grantPersonalContext(workspace.getId(), otherAccount, 1);

        assertThat(granted(delete().expectStatus().isOk())).isFalse();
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
                        "SELECT revoked_at IS NULL FROM slack_personal_context_grant WHERE account_id = ? AND workspace_id = ?",
                        Boolean.class,
                        otherAccount,
                        workspace.getId()))
                .isTrue();
    }

    @Test
    @WithMentorUser
    void shouldDeleteTheGrantWhenSlackIsDisconnected() {
        put(1).expectStatus().isOk().expectBody(Void.class);

        transactions.executeWithoutResult(status -> contentEraser.eraseWorkspace(workspace.getId()));

        assertThat(rows()).isZero();
    }

    private long link(String slackUserId, long owner) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(owner).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setTeamKey(team);
        identity.setProviderUserKey(slackUserId);
        return Objects.requireNonNull(identities.saveAndFlush(identity).getId());
    }

    private WebTestClient.ResponseSpec put(int terms) {
        return http.put()
                .uri("/workspaces/{slug}/slack/me/personal-context", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("termsVersion", terms))
                .exchange();
    }

    private WebTestClient.ResponseSpec delete() {
        return http.delete()
                .uri("/workspaces/{slug}/slack/me/personal-context", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private static boolean granted(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectBody(SlackUserWorkspacePreferencesDTO.class)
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
                "UPDATE slack_personal_context_grant SET revoked_at = now() WHERE account_id = ? AND workspace_id = ?",
                account,
                workspace.getId());
    }

    private long rows() {
        return count("SELECT count(*) FROM slack_personal_context_grant WHERE account_id = ? AND workspace_id = ?");
    }

    private long revokedRows() {
        return count(
                "SELECT count(*) FROM slack_personal_context_grant WHERE account_id = ? AND workspace_id = ? AND revoked_at IS NOT NULL");
    }

    private long generationOfRow() {
        return count("SELECT generation FROM slack_personal_context_grant WHERE account_id = ? AND workspace_id = ?");
    }

    private long count(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, account, workspace.getId()));
    }
}
