package de.tum.cit.aet.hephaestus.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.notifications.delivery.WorkspaceAlertEmailPreparation;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** Who gets an email when a provider refuses a workspace's token, from the refusal to the relay. */
@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class WorkspaceAlertEmailIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionProblemService recorder;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private CapturingJavaMailSender sender;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private AccountMembershipQuery memberships;

    @Autowired
    private SqlStatementCounter statements;

    private Workspace workspace;
    private Connection connection;
    private long owner;

    @BeforeEach
    void setUp() {
        SilentModeRows.turnOff(fixtureSql);
        String suffix = UUID.randomUUID().toString();
        var user = persistUser("alerts-" + suffix);
        workspace = createWorkspace("alerts-" + suffix, "Alerts", "alerts-org", AccountType.ORG, user);
        owner = verified(accountId(user));
        connection = ConnectionFixtures.slack(workspace.getId(), new SlackConfig("T" + suffix, "Alerts", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.save(connection);
    }

    @Test
    void selectingManyRecipientsDoesNotReadEachAccountInTheConnectionTransaction() {
        var problem = new ConnectionProblemChangedEvent(
                connection.getId(),
                workspace.getId(),
                IntegrationKind.SLACK,
                ConnectionProblemType.CREDENTIAL_REFUSED,
                false,
                1L,
                Instant.now());
        var requests = new ArrayList<Object>();
        var preparation = new WorkspaceAlertEmailPreparation(memberships, requests::add);
        var one = statements.measure(() -> {
            preparation.on(problem);
            return requests.size();
        });
        assertThat(one.value()).isOne();
        assertThat(one.sql()).isNotEmpty();

        requests.clear();
        for (int i = 0; i < 24; i++) member(WorkspaceRole.ADMIN);
        var many = statements.measure(() -> {
            preparation.on(problem);
            return requests.size();
        });
        assertThat(many.value()).isEqualTo(25);
        assertThat(many.sql()).hasSameSizeAs(one.sql());
    }

    @Test
    void shouldSendOneEmailForARefusedTokenToEachOwnerAndAdminWhoMadeNoChoice() {
        long admin = member(WorkspaceRole.ADMIN);
        long member = member(WorkspaceRole.MEMBER);

        refuse();
        refuse();

        assertThat(emailsTo(owner)).hasSize(1);
        assertThat(emailsTo(admin)).hasSize(1);
        assertThat(emailsTo(member)).isEmpty();
    }

    @Test
    void shouldSendNothingToAnAdminWhoTurnedTheEmailOff() {
        long admin = member(WorkspaceRole.ADMIN);
        subscriptions.update(
                admin,
                new UpdateNotificationPreferencesDTO(false),
                EntityTagPrecondition.parse(subscriptions.get(admin).etag()));

        refuse();

        // Delivery clears the payload. The receipt keeps the kind in the idempotency key.
        assertThat(jdbc.queryForList("""
                SELECT subject_account_id FROM agent_action
                WHERE kind = 'EMAIL' AND starts_with(idempotency_key, 'email:workspace_alert:')
                  AND subject_account_id IN (?, ?)
                """, Long.class, admin, owner)).containsExactly(owner);
        assertThat(emailsTo(admin)).isEmpty();
        assertThat(emailsTo(owner)).hasSize(1);
    }

    @Test
    void shouldStopAfterTheUnsubscribeLinkOfTheFirstEmail() throws MessagingException {
        long admin = member(WorkspaceRole.ADMIN);
        refuse();
        String link = emailsTo(owner).getFirst().getHeader("List-Unsubscribe")[0];
        String token = subscriptions
                .unsubscribeToken(owner, NotificationSubscriptionKind.WORKSPACE_ALERTS, Instant.now())
                .orElseThrow();
        assertThat(link).contains(token);
        subscriptions.unsubscribe(token);

        recorder.report(connection.getId(), workspace.getId(), ConnectionProblemType.CREDENTIAL_REFUSED, true);
        ActionTestSupport.drain(executor, jdbc);
        refuse();

        assertThat(emailsTo(admin)).hasSize(3);
        assertThat(emailsTo(owner)).hasSize(1);
    }

    @Test
    void shouldPromiseNoDateWhenAnAdminErasedTheSlackDataBeforeTheEmailWasSent() throws Exception {
        var removal = new ProviderUninstalls.Report("APP_UNINSTALLED", "removed", "Slack app_uninstalled received");
        lifecycle.recordRefusedCredential(
                workspace.getId(),
                connection.fencingToken(),
                removal,
                Instant.now().plus(Duration.ofDays(7)));
        recorder.reportEnded(connection.getId(), workspace.getId());

        lifecycle.disconnectForErasure(
                connections.findById(connection.getId()).orElseThrow(),
                new ConnectionLifecycle.Cause("DISCONNECT", "SYSTEM", null, "erase-now", null),
                () -> {});
        ActionTestSupport.drain(executor, jdbc);

        var content = new ByteArrayOutputStream();
        assertThat(emailsTo(owner)).hasSize(1);
        emailsTo(owner).getFirst().writeTo(content);
        assertThat(content.toString(StandardCharsets.UTF_8))
                .contains("Slack ended the access")
                .doesNotContain("before that date");
    }

    /** GitLab or its limit can be away for some minutes. An email then asks for a change that nobody has to make. */
    @Test
    void shouldSendAnEmailAboutAWebhookOnlyAfterARefusalAndThenAlsoAboutItsEnd() {
        connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.invalid", 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.save(connection);

        reportUnconfirmedWebhook(false);
        endUnconfirmedWebhook();
        assertThat(emailsTo(owner)).isEmpty();

        reportUnconfirmedWebhook(false);
        reportUnconfirmedWebhook(true);
        assertThat(emailsTo(owner)).hasSize(1);

        endUnconfirmedWebhook();
        assertThat(emailsTo(owner)).hasSize(2);
    }

    private void reportUnconfirmedWebhook(boolean refused) {
        recorder.reportUnconfirmedWebhooks(connection.fencingToken(), workspace.getId(), Set.of(), refused);
        ActionTestSupport.drain(executor, jdbc);
    }

    private void endUnconfirmedWebhook() {
        recorder.observeWebhooks(
                connection.fencingToken(), workspace.getId(), ConnectionProblemType.WEBHOOK_UNAVAILABLE, true);
        ActionTestSupport.drain(executor, jdbc);
    }

    private void refuse() {
        recorder.report(connection.getId(), workspace.getId(), ConnectionProblemType.CREDENTIAL_REFUSED, false);
        ActionTestSupport.drain(executor, jdbc);
    }

    private long member(WorkspaceRole role) {
        long account = verified(Objects.requireNonNull(
                persistAccount("Member " + UUID.randomUUID()).getId()));
        workspaceMembershipService.createMembership(workspace, account, role);
        return account;
    }

    private long verified(long accountId) {
        var account = accountRepository.findById(accountId).orElseThrow();
        AccountFixtures.moveTo(account, Account.Status.ACTIVE);
        account.setPrimaryEmail(address(accountId));
        account.setPrimaryEmailVerifiedAt(Instant.now());
        accountRepository.saveAndFlush(account);
        return accountId;
    }

    private String address(long accountId) {
        return "alerts-" + accountId + "-" + workspace.getWorkspaceSlug() + "@hephaestus.test";
    }

    private List<MimeMessage> emailsTo(long accountId) {
        return sender.sent().stream()
                .filter(message -> recipient(message).equals(address(accountId)))
                .toList();
    }

    private static String recipient(MimeMessage message) {
        try {
            return ((InternetAddress) message.getRecipients(Message.RecipientType.TO)[0]).getAddress();
        } catch (MessagingException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
