package de.tum.cit.aet.hephaestus.notifications.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.commands.GitHubAlertsConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.GitLabAlertsConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.commands.OutlineAlertsConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.SlackAlertsConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailMessage;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailNotice.Prepared;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailTestSupport;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailUnsubscribeLinks;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.Emails;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class WorkspaceAlertEmailListenerTest extends BaseUnitTest {
    private static final String WORKSPACE = "https://hephaestus.example/w/owned";
    private static final Instant NOW = Instant.parse("2026-09-13T12:00:00Z");
    private final ConnectionProblemQuery problems = mock(ConnectionProblemQuery.class);
    private final EndedConnections endedConnections = mock(EndedConnections.class);
    private final AccountMembershipQuery memberships = mock(AccountMembershipQuery.class);
    private final AccountContactQuery contacts = mock(AccountContactQuery.class);
    private final NotificationSubscriptionService subscriptions = mock(NotificationSubscriptionService.class);
    private final EmailRenderer renderer = EmailTestSupport.renderer();
    private final Emails emails = mock(Emails.class);
    private final EmailUnsubscribeLinks links = mock(EmailUnsubscribeLinks.class);
    private final WorkspaceAlertEmailListener listener = new WorkspaceAlertEmailListener(
            problems,
            endedConnections,
            memberships,
            contacts,
            subscriptions,
            renderer,
            emails,
            links,
            Clock.fixed(NOW, ZoneOffset.UTC),
            List.of(
                    GitHubAlertsConfig.githubAlertText(),
                    GitLabAlertsConfig.gitlabAlertText(),
                    SlackAlertsConfig.slackAlertText(),
                    OutlineAlertsConfig.outlineAlertText()),
            () -> Map.of(
                    QuillroomConnection.KIND.path(),
                    new Connections.Tool(
                            true, QuillroomConnection.KIND.family().name(), QuillroomConnection.KIND.displayName())));
    private final ConnectionProblemChangedEvent change = new ConnectionProblemChangedEvent(
            3L, 7L, IntegrationKind.SLACK, ConnectionProblemType.CREDENTIAL_REFUSED, false, 1L, NOW);

    @Test
    void shouldSkipTheOutboxWhenTheAccountCannotReceiveNotifications() {
        when(subscriptions.prepareWorkspaceAlerts(42L)).thenReturn(false);

        listener.on(new WorkspaceAlertEmailRequested(change, 42L));

        verifyNoInteractions(emails);
    }

    @Test
    void shouldSuppressAnIncidentSupersededByRecovery() {
        assertThat(listener.prepare(new WorkspaceAlertEmailRequested(change, 42L)))
                .isEqualTo(Prepared.withhold(Outcome.EXPIRED));
        verifyNoInteractions(contacts, subscriptions);
    }

    @Test
    void shouldHonorOptOutBeforeDelivery() {
        when(problems.isCurrent(change)).thenReturn(true);
        assertThat(listener.prepare(new WorkspaceAlertEmailRequested(change, 42L)))
                .isEqualTo(Prepared.withhold(Outcome.UNSUBSCRIBED));
    }

    @Test
    void shouldNotSendToAnAdministratorOfOnlyADifferentWorkspace() {
        when(problems.isCurrent(change)).thenReturn(true);
        when(subscriptions.unsubscribeToken(42L, NotificationSubscriptionKind.WORKSPACE_ALERTS, NOW))
                .thenReturn(Optional.of("token"));
        when(contacts.activeVerifiedPrimaryEmail(42L)).thenReturn(Optional.of("admin@example.org"));
        when(memberships.membershipsForAccount(42L))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(8L, "other", "Other", Role.ADMIN)));
        assertThat(listener.prepare(new WorkspaceAlertEmailRequested(change, 42L)))
                .isEqualTo(Prepared.withhold(Outcome.NO_RECIPIENT));
    }

    @Test
    void shouldSendToTheCurrentSubscribedWorkspaceOwnerWithUnsubscribeHeaders() {
        when(problems.isCurrent(change)).thenReturn(true);
        when(subscriptions.unsubscribeToken(42L, NotificationSubscriptionKind.WORKSPACE_ALERTS, NOW))
                .thenReturn(Optional.of("token"));
        when(contacts.activeVerifiedPrimaryEmail(42L)).thenReturn(Optional.of("admin@example.org"));
        when(memberships.membershipsForAccount(42L))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(7L, "owned", "Owned", Role.OWNER)));
        when(links.url("token")).thenReturn("https://example.org/unsubscribe/token");
        when(links.confirmationUrl("token")).thenReturn("https://example.org/unsubscribe/token/confirm");
        when(emails.configured()).thenReturn(true);
        when(problems.findAction(change)).thenReturn(Optional.of(ConnectionProblemAction.RECONNECT));
        EmailMessage message = sent(listener.prepare(new WorkspaceAlertEmailRequested(change, 42L)));
        assertThat(message.to()).isEqualTo("admin@example.org");
        assertThat(message.unsubscribeUrl()).isEqualTo("https://example.org/unsubscribe/token");
    }

    /** Every alert that an email tells of, so a new tool or problem needs a page that exists. */
    static Stream<Arguments> alerts() {
        return IntegrationKind.linked()
                .flatMap(kind -> Arrays.stream(ConnectionProblemType.values())
                        .filter(WorkspaceAlertEmailListener::announces)
                        .flatMap(problem ->
                                Stream.of(false, true).map(recovered -> Arguments.of(kind, problem, recovered))));
    }

    @ParameterizedTest
    @MethodSource("alerts")
    void shouldNameTheToolAndTheWorkspaceAndOpenAPageThatExists(
            IntegrationKind kind, ConnectionProblemType problem, boolean recovered) throws IOException {
        EmailMessage message = alert(kind, problem, recovered);

        assertThat(message.subject()).containsIgnoringCase(kind.name()).contains("Owned");
        // Hephaestus sees a refused token. It does not see who ended it, or why.
        assertThat(message.text()).doesNotContainIgnoringCase("revoked").doesNotContain("%s");
        assertThat(link(message)).startsWith(WORKSPACE + "/");
        String[] address = link(message).substring(WORKSPACE.length()).split("\\?", 2);
        assertThat(Files.readString(Path.of("../../webapp/src/routeTree.gen.ts")))
                .contains("'/w/$workspaceSlug" + address[0] + "'");
        // The page opens the level that its address names. It reads the kind of level from this list.
        assertThat(address[1]).isEqualTo("detail=connection:3");
        assertThat(
                        Files.readString(
                                Path.of(
                                        "../../webapp/src/routes/_authenticated/w/$workspaceSlug/admin/integrations/-integrations-search.ts")))
                .contains("INTEGRATION_LEVELS = [\"connection\"");
    }

    /** Every alert that the server reports today. */
    @ParameterizedTest
    @CsvSource({
        "GITHUB,CREDENTIAL_REFUSED,false,/admin/integrations?detail=connection:3,GitHub no longer accepts the connection to Owned",
        "GITHUB,CREDENTIAL_REFUSED,true,/admin/integrations?detail=connection:3,Alert closed: GitHub no longer accepts the connection to Owned",
        "GITHUB,PROVIDER_SUSPENDED,false,/admin/integrations?detail=connection:3,The Hephaestus app for Owned is suspended in GitHub",
        "GITHUB,PROVIDER_SUSPENDED,true,/admin/integrations?detail=connection:3,Alert closed: the Hephaestus app for Owned is suspended in GitHub",
        "GITHUB,PROVIDER_REFUSED,false,/admin/integrations?detail=connection:3,GitHub refuses the Hephaestus app for Owned",
        "GITHUB,PROVIDER_REFUSED,true,/admin/integrations?detail=connection:3,Alert closed: GitHub refuses the Hephaestus app for Owned",
        "GITLAB,CREDENTIAL_EXPIRING,false,/admin/integrations?detail=connection:3,The GitLab token for Owned needs a replacement",
        "GITLAB,CREDENTIAL_EXPIRING,true,/admin/integrations?detail=connection:3,Alert closed: the GitLab token for Owned needs a replacement",
        "GITLAB,CREDENTIAL_SHARED,false,/admin/integrations?detail=connection:3,Another workspace uses the GitLab token for Owned",
        "GITLAB,CREDENTIAL_SHARED,true,/admin/integrations?detail=connection:3,Alert closed: another workspace uses the GitLab token for Owned",
        "GITLAB,CREDENTIAL_REFUSED,false,/admin/integrations?detail=connection:3,GitLab no longer accepts the connection to Owned",
        "GITLAB,CREDENTIAL_REFUSED,true,/admin/integrations?detail=connection:3,Alert closed: GitLab no longer accepts the connection to Owned",
        "GITLAB,WEBHOOK_UNAVAILABLE,false,/admin/integrations?detail=connection:3,Hephaestus could not confirm live changes from GitLab for Owned",
        "GITLAB,WEBHOOK_UNAVAILABLE,true,/admin/integrations?detail=connection:3,Alert closed: Hephaestus could not confirm live changes from GitLab for Owned",
        "OUTLINE,WEBHOOK_UNAVAILABLE,false,/admin/integrations?detail=connection:3,Hephaestus could not confirm live changes from Outline for Owned",
        "OUTLINE,WEBHOOK_UNAVAILABLE,true,/admin/integrations?detail=connection:3,Alert closed: Hephaestus could not confirm live changes from Outline for Owned",
        "SLACK,CREDENTIAL_REFUSED,false,/admin/integrations?detail=connection:3,Slack did not confirm the token for Owned",
        "SLACK,CREDENTIAL_REFUSED,true,/admin/integrations?detail=connection:3,Alert closed: Slack did not confirm the token for Owned"
    })
    void shouldNameTheProblemAndOpenThePageThatFixesIt(
            IntegrationKind kind, ConnectionProblemType problem, boolean recovered, String path, String subject) {
        EmailMessage message = alert(kind, problem, recovered);

        assertThat(message.subject()).isEqualTo(subject);
        assertThat(link(message)).isEqualTo(WORKSPACE + path);
        assertThat(message.html()).contains("href=\"" + WORKSPACE + path + "\"");
    }

    @Test
    void shouldLinkToGitHubOnlyWhileTheAppIsSuspendedThere() {
        String installations = "https://github.com/settings/installations";

        EmailMessage suspended = alert(IntegrationKind.GITHUB, ConnectionProblemType.PROVIDER_SUSPENDED, false);
        assertThat(suspended.text()).contains("Manage installation on GitHub: " + installations);
        assertThat(suspended.html()).contains("href=\"" + installations + "\"");

        EmailMessage active = alert(IntegrationKind.GITHUB, ConnectionProblemType.PROVIDER_SUSPENDED, true);
        assertThat(active.text()).doesNotContain("Manage installation on GitHub");
        assertThat(active.html()).doesNotContain("Manage installation on GitHub");
    }

    @ParameterizedTest
    @CsvSource({
        "GITHUB,CREDENTIAL_REFUSED,Nothing syncs from GitHub while it refuses the token. Replace the token.",
        "GITHUB,PROVIDER_SUSPENDED,'Until the suspension ends, Hephaestus syncs nothing from GitHub and posts no feedback there. The rest of the workspace keeps working. Unsuspend the app in GitHub. A sync then starts by itself.'",
        "GITHUB,PROVIDER_REFUSED,'In GitHub, check that the organization or account allows the app and the IP address of the Hephaestus server. If it allows both, the server log helps to find the reason. Ask the operator of your Hephaestus instance to fix it.'",
        "GITLAB,CREDENTIAL_EXPIRING,Hephaestus has no new token for GitLab. Replace the token.",
        "GITLAB,CREDENTIAL_SHARED,'Another workspace uses the same GitLab token, so Hephaestus does not renew it. Create a separate one for this workspace in GitLab. Replace the token.'",
        "GITLAB,WEBHOOK_UNAVAILABLE,'so some changes may show only after a sync. Give the token the Owner role on the group, or the Maintainer role on its projects.'",
        "OUTLINE,WEBHOOK_UNAVAILABLE,'so some changes may show only after a sync. Check that the owner of the API key can manage webhooks in Outline.'",
        "SLACK,CREDENTIAL_REFUSED,'If someone removed the app in Slack, select Disconnect Slack, which erases the data now. If the app is still installed, allow the IP address of the Hephaestus server in the settings of the Slack app, or replace the token. To replace the token, connect Slack again.'"
    })
    void shouldAskForTheActionThatTheServerOffers(IntegrationKind kind, ConnectionProblemType problem, String text) {
        assertThat(alert(kind, problem, false).text()).contains(text);
    }

    /** An admin can erase the data before its date, and an erasure can be due while the email still waits. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"PT0S", "PT-1M"})
    void shouldPromiseNoDateAndNoRecoveryOnceTheSlackDataNoLongerWaits(@Nullable Duration untilErasure) {
        slackEnded(untilErasure == null ? null : NOW.plus(untilErasure));

        assertThat(alert(IntegrationKind.SLACK, ConnectionProblemType.CREDENTIAL_REFUSED, false)
                        .text())
                .contains("Slack ended the access", "Hephaestus deletes the messages", "add each channel")
                .doesNotContain("the date", "before that date", "To keep them");
    }

    @Test
    void shouldAskForTheOperatorWhoHoldsTheKeyOfTheGitHubApp() {
        var problem = ConnectionProblemType.CREDENTIAL_REFUSED;
        var action = ConnectionFixtures.actionOf(problem, new GitHubAppConfig(100L, null));

        assertThat(alert(IntegrationKind.GITHUB, problem, false, action).text())
                .contains(
                        "Nothing syncs from GitHub while it refuses the token. Ask the operator of your Hephaestus instance to fix it.");
    }

    @Test
    void shouldSayWhichSlackDataWaitsForItsErasure() {
        slackEnded(NOW.plusSeconds(1));

        EmailMessage message = alert(IntegrationKind.SLACK, ConnectionProblemType.CREDENTIAL_REFUSED, false);

        assertThat(message.subject()).isEqualTo("Slack no longer accepts the connection to Owned");
        assertThat(message.text())
                .contains(
                        "It deletes them, and the practice results and feedback that came from them, on the date that Integrations → Slack shows. To keep them, connect the same Slack workspace before that date.");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSayWhenSlackChannelsNeedToBeAddedAndActivatedAgain(boolean recovered) {
        if (!recovered) slackEnded(NOW.plusSeconds(1));

        assertThat(alert(IntegrationKind.SLACK, ConnectionProblemType.CREDENTIAL_REFUSED, recovered)
                        .text())
                .contains(
                        "If Hephaestus had already deleted the Slack data, add each channel that you want again, then select Activate monitoring");
    }

    @Test
    void shouldNotSayThatDataWasErasedBeforeTheSlackConnectionEnds() {
        when(endedConnections.find(7L, 3L)).thenReturn(Optional.empty());

        assertThat(alert(IntegrationKind.SLACK, ConnectionProblemType.CREDENTIAL_REFUSED, false)
                        .text())
                .contains(
                        "Slack did not confirm the token",
                        "This alone erases nothing. Messages are still deleted when their retention period ends.",
                        "connect Slack again")
                .doesNotContain("had already deleted", "It deletes them", "add each channel", "before that date");
    }

    @Test
    void shouldAskForANewOutlineKeyAndNotForANewConnection() {
        assertThat(alert(IntegrationKind.OUTLINE, ConnectionProblemType.CREDENTIAL_REFUSED, false)
                        .text())
                .contains("suspended its owner", "Replace the API key")
                .doesNotContain("connect it again");
    }

    @Test
    void shouldNameTheInstalledToolForAStoredAlertWithoutCustomWording() {
        var key = IntegrationKind.fromName(QuillroomConnection.KIND.name());
        assertThat(alert(key, ConnectionProblemType.CREDENTIAL_REFUSED, false, ConnectionProblemAction.RECONNECT)
                        .text())
                .contains(QuillroomConnection.KIND.displayName());
    }

    private void slackEnded(@Nullable Instant eraseAfter) {
        when(endedConnections.find(7L, 3L)).thenReturn(Optional.of(new EndedConnection(2L, eraseAfter)));
    }

    private EmailMessage alert(IntegrationKind kind, ConnectionProblemType problem, boolean recovered) {
        return alert(kind, problem, recovered, actionOf(kind, problem));
    }

    private EmailMessage alert(
            IntegrationKind kind, ConnectionProblemType problem, boolean recovered, ConnectionProblemAction action) {
        var event = new ConnectionProblemChangedEvent(3L, 7L, kind, problem, recovered, 1L, NOW);
        when(problems.isCurrent(event)).thenReturn(true);
        when(problems.findAction(event)).thenReturn(Optional.of(action));
        when(subscriptions.unsubscribeToken(42L, NotificationSubscriptionKind.WORKSPACE_ALERTS, NOW))
                .thenReturn(Optional.of("token"));
        when(contacts.activeVerifiedPrimaryEmail(42L)).thenReturn(Optional.of("admin@example.org"));
        when(memberships.membershipsForAccount(42L))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(7L, "owned", "Owned", Role.ADMIN)));
        when(links.url("token")).thenReturn("https://example.org/unsubscribe/token");
        when(links.confirmationUrl("token")).thenReturn("https://example.org/unsubscribe/token/confirm");
        when(emails.configured()).thenReturn(true);
        return sent(listener.prepare(new WorkspaceAlertEmailRequested(event, 42L)));
    }

    /** The action that the server offers for the connection which can report the problem. */
    private static ConnectionProblemAction actionOf(IntegrationKind kind, ConnectionProblemType problem) {
        ConnectionConfig config = switch (kind.name()) {
            case "GITHUB" ->
                problem == ConnectionProblemType.PROVIDER_SUSPENDED || problem == ConnectionProblemType.PROVIDER_REFUSED
                        ? new GitHubAppConfig(100L, null)
                        : new GitHubPatConfig(null);
            case "GITLAB" -> new GitLabConfig("https://gitlab.com", 42L, null);
            case "SLACK" -> new SlackConfig("T1", "Acme", null);
            case "OUTLINE" -> new OutlineConfig("https://wiki.example.com", null);
            case "FIGMA" -> TestTool.figma("writer");
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
        return ConnectionFixtures.actionOf(problem, config);
    }

    private static String link(EmailMessage message) {
        String label = "Open in Hephaestus: ";
        return message.text()
                .lines()
                .filter(line -> line.startsWith(label))
                .map(line -> line.substring(label.length()))
                .findFirst()
                .orElseThrow();
    }

    private static EmailMessage sent(Prepared prepared) {
        assertThat(prepared).isInstanceOf(Prepared.Send.class);
        return ((Prepared.Send) prepared).message();
    }
}
