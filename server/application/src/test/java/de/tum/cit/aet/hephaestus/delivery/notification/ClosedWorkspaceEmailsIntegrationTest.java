package de.tum.cit.aet.hephaestus.delivery.notification;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.delivery.notification.email.Emails;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceClosing;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
    private WorkspaceClosing closing;

    @Autowired
    private ClosedWorkspaces closed;

    @Autowired
    private AccountContactQuery contacts;

    @Autowired
    private AccountDirectory accounts;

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
    private JdbcTemplate jdbc;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private CapturingJavaMailSender mailSender;

    @Autowired
    private InstanceSettingsService settings;

    @BeforeEach
    void releaseSilentMode() {
        var current = settings.get();
        if (current.isSilentModeEngaged()) {
            settings.updateSilentMode(
                    false, null, null, EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
        }
    }

    @Test
    void shouldEmailEachOwnerOnceInAPeriodAndAgainInTheNextOne() throws Exception {
        User owner = persistUser("closed-notice-owner");
        Workspace workspace =
                createWorkspace("closed-notice", "Closed notice", "closed-notice", AccountType.ORG, owner);
        User late = persistUser("closed-notice-late-owner");
        workspaceMembershipService.createMembership(workspace, accountId(late), WorkspaceRole.OWNER);
        User admin = persistUser("closed-notice-admin");
        workspaceMembershipService.createMembership(workspace, accountId(admin), WorkspaceRole.ADMIN);
        verified(accountId(owner));
        verified(accountId(admin));
        transactionTemplate.executeWithoutResult(status -> closing.close(workspace.getId()));

        passAt(Instant.now());
        passAt(Instant.now());
        assertThat(recipients(workspace))
                .as("an owner once; not the owner without an address, nor the admin, who cannot decide")
                .containsExactly(accountId(owner));

        verified(accountId(late));
        passAt(Instant.now());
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
        passAt(Instant.now());
        assertThat(recipients(workspace)).as("a sent email is not queued again").hasSize(2);

        passAt(Instant.now().plus(ClosedWorkspaceEmails.PERIOD));
        assertThat(recipients(workspace))
                .as("each owner again, while nobody decided")
                .containsExactlyInAnyOrder(accountId(owner), accountId(late), accountId(owner), accountId(late));
    }

    @Test
    void shouldEmailNobodyOnceAnOwnerSetTheErasureDate() {
        User owner = persistUser("decided-notice-owner");
        Workspace workspace =
                createWorkspace("decided-notice", "Decided notice", "decided-notice", AccountType.ORG, owner);
        verified(accountId(owner));
        transactionTemplate.executeWithoutResult(status -> closing.close(workspace.getId()));
        jdbc.update("UPDATE workspace SET erase_after = now() + interval '30 days' WHERE id = ?", workspace.getId());

        passAt(Instant.now());

        assertThat(recipients(workspace)).isEmpty();
    }

    /** The hourly pass, built here so that no scheduler lock skips it. The outbox sends through the bean. */
    private void passAt(Instant now) {
        new ClosedWorkspaceEmails(
                        closed,
                        contacts,
                        accounts,
                        memberships,
                        renderer,
                        outbox,
                        egress,
                        transactionTemplate,
                        Clock.fixed(now, ZoneOffset.UTC))
                .requestDue();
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

    /** Gives the account an active status and a verified address, as a person who signed in has. */
    private void verified(long accountId) {
        Account account = accountRepository.findById(accountId).orElseThrow();
        AccountFixtures.moveTo(account, Account.Status.ACTIVE);
        account.setPrimaryEmail("closed-" + UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        accountRepository.save(account);
    }
}
