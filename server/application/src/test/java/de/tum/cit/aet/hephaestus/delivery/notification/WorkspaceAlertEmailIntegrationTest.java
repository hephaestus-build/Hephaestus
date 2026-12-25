package de.tum.cit.aet.hephaestus.delivery.notification;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
    private InstanceSettingsService settings;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private Connection connection;
    private long owner;

    @BeforeEach
    void setUp() {
        var current = settings.get();
        if (current.isSilentModeEngaged()) {
            settings.updateSilentMode(
                    false, null, null, EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
        }
        String suffix = UUID.randomUUID().toString();
        var user = persistUser("alerts-" + suffix);
        workspace = createWorkspace("alerts-" + suffix, "Alerts", "alerts-org", AccountType.ORG, user);
        owner = verified(accountId(user));
        connection =
                new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T" + suffix, "Alerts", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.save(connection);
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
                new UpdateNotificationPreferencesDTO(false, false, null),
                EntityTagPrecondition.parse(subscriptions.get(admin).etag()),
                false);

        refuse();

        assertThat(emailsTo(admin)).isEmpty();
        assertThat(emailsTo(owner)).hasSize(1);
    }

    @Test
    void shouldStopAfterTheUnsubscribeLinkOfTheFirstEmail() throws MessagingException {
        long admin = member(WorkspaceRole.ADMIN);
        refuse();
        String link = emailsTo(owner).getFirst().getHeader("List-Unsubscribe")[0];
        String token = subscriptions
                .unsubscribeToken(owner, NotificationSubscriptionKind.WORKSPACE_ALERTS)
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
