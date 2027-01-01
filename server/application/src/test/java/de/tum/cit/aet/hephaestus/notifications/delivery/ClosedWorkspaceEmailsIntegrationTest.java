package de.tum.cit.aet.hephaestus.notifications.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.Emails;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.ClosedWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The hourly pass queues the emails about a closed workspace on the outbox. Their text is proven by
 * {@code ClosedWorkspaceEmailsTest}; this class proves who gets one, and when, through the real transactions.
 */
@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class ClosedWorkspaceEmailsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private AccountWorkspaces accountWorkspaces;

    @Autowired
    private ClosedWorkspaces closed;

    @Autowired
    private AccountContactQuery contacts;

    @Autowired
    private People accounts;

    @Autowired
    private AccountMembershipQuery memberships;

    @Autowired
    private EmailRenderer renderer;

    @Autowired
    private Emails outbox;

    @Autowired
    private OutboundEgressGuard egress;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private OrganizationJobAspect organizationJobs;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private CapturingJavaMailSender mailSender;

    @BeforeEach
    void releaseSilentMode() {
        SilentModeRows.turnOff(fixtureSql);
        // A request and a worker do these in their organization. Only the daily job starts without one.
        workspaceMembershipService = fixtureSql.asCaller(workspaceMembershipService);
        accountRepository = fixtureSql.asCaller(accountRepository);
        executor = fixtureSql.asCaller(executor);
    }

    @UnboundEntryPoint
    @Test
    void shouldEmailEachOwnerOnceAndAgainThirtyDaysAfterTheLastEmail() throws Exception {
        ProviderUser owner = persistUser("closed-notice-owner");
        Workspace workspace =
                createWorkspace("closed-notice", "Closed notice", "closed-notice", AccountType.ORG, owner);
        ProviderUser late = persistUser("closed-notice-late-owner");
        workspaceMembershipService.createMembership(workspace, accountId(late), WorkspaceRole.OWNER);
        ProviderUser admin = persistUser("closed-notice-admin");
        workspaceMembershipService.createMembership(workspace, accountId(admin), WorkspaceRole.ADMIN);
        verified(accountId(owner));
        verified(accountId(admin));
        close(workspace);

        pass();
        pass();
        assertThat(recipients(workspace))
                .as("an owner once; not the owner without an address, nor the admin, who cannot decide")
                .containsExactly(accountId(owner));

        verified(accountId(late));
        pass();
        assertThat(recipients(workspace))
                .as("an owner who verifies an address later is told too")
                .containsExactlyInAnyOrder(accountId(owner), accountId(late));

        UUID action = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id = ? AND subject_account_id = ?"
                        + " AND idempotency_key LIKE 'email:workspace_closed:%'",
                UUID.class, workspace.getId(), accountId(owner)));
        assertThat(executor.runNow(action))
                .hasValueSatisfying(result -> assertThat(result).isInstanceOf(ActionResult.Done.class));
        assertThat(mailSender.sent().getLast().getAllRecipients())
                .extracting(Object::toString)
                .containsExactly(accountRepository
                        .findById(accountId(owner))
                        .orElseThrow()
                        .getPrimaryEmail());
        endedDaysAgo(action, 29);
        pass();
        assertThat(recipients(workspace)).as("a sent email is not queued again").hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE id = ?", Long.class, action))
                .as("the outbox still has the sent email")
                .isEqualTo(1L);

        endedDaysAgo(action, 31);
        assertThat(recipients(workspace)).as("the outbox forgot the sent email").containsExactly(accountId(late));
        pass();
        assertThat(recipients(workspace))
                .as("the owner again, while nobody decided")
                .containsExactlyInAnyOrder(accountId(owner), accountId(late));
    }

    @UnboundEntryPoint
    @Test
    void shouldEmailNobodyOnceAnOwnerSetTheErasureDate() {
        ProviderUser owner = persistUser("decided-notice-owner");
        Workspace workspace =
                createWorkspace("decided-notice", "Decided notice", "decided-notice", AccountType.ORG, owner);
        verified(accountId(owner));
        close(workspace);
        jdbc.update("UPDATE workspace SET erase_after = now() + interval '30 days' WHERE id = ?", workspace.getId());

        pass();

        assertThat(recipients(workspace)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldAskNobodyAboutAWorkspaceThatAnOwnerDeleted() {
        ProviderUser owner = persistUser("deleted-notice-owner");
        Workspace workspace =
                createWorkspace("deleted-notice", "Deleted notice", "deleted-notice", AccountType.ORG, owner);
        verified(accountId(owner));
        close(workspace);
        jdbc.update(
                "UPDATE workspace SET status = 'SUSPENDED', deletion_requested_at = now() WHERE id = ?",
                workspace.getId());

        pass();

        assertThat(recipients(workspace)).isEmpty();
        assertThat(fixtureSql.asCaller(closed).undecided())
                .noneMatch(undecided -> undecided.workspaceId() == workspace.getId());
    }

    /** Moves the end of the action into the past and runs the outbox, which deletes what ended too long ago. */
    private void endedDaysAgo(UUID action, int days) {
        fixtureSql
                .first()
                .bind()
                .run(() -> transactionTemplate.executeWithoutResult(status -> {
                    // A trigger keeps an ended action as it is.
                    jdbc.execute("SET LOCAL session_replication_role = replica");
                    jdbc.update(
                            "UPDATE agent_action SET ended_at = now() - make_interval(days => ?) WHERE id = ?",
                            days,
                            action);
                }));
        executor.runDue();
    }

    /** The hourly pass, built here so that no scheduler lock skips it. The outbox sends through the bean. */
    private void pass() {
        var schedule = new AspectJProxyFactory(new ClosedWorkspaceEmails(
                closed,
                contacts,
                accounts,
                memberships,
                renderer,
                outbox,
                egress,
                transactionTemplate,
                Clock.systemUTC()));
        schedule.setProxyTargetClass(true);
        schedule.addAspect(organizationJobs);
        schedule.<ClosedWorkspaceEmails>getProxy().requestDue();
    }

    /** By the key, because an ended action keeps no payload. */
    private List<Long> recipients(Workspace workspace) {
        return jdbc
                .queryForList(
                        "SELECT subject_account_id FROM agent_action WHERE workspace_id = ?"
                                + " AND idempotency_key LIKE 'email:workspace_closed:%'",
                        Long.class, workspace.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void close(Workspace workspace) {
        fixtureSql
                .first()
                .bind()
                .run(() ->
                        transactionTemplate.executeWithoutResult(status -> accountWorkspaces.close(workspace.getId())));
    }

    /** Gives the account an active status and a verified address, as a person who signed in has. */
    private void verified(long accountId) {
        Account account = accountRepository.findById(accountId).orElseThrow();
        AccountFixtures.moveTo(account, Account.Status.ACTIVE);
        account.setPrimaryEmail("closed-" + UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        accountRepository.save(account);
    }
}
