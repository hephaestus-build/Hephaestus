package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class SlackUserPreferencesServiceTest extends BaseUnitTest {

    private static final long ACCOUNT_ID = 10L;
    private static final long SLACK_PROVIDER_ID = 99L;

    @Mock
    private AccountIdentityQuery accountIdentityQuery;

    @Mock
    private AccountMembershipQuery membershipQuery;

    @Mock
    private GitProviderRegistry gitProviderRegistry;

    @Mock
    private ConnectionService connectionRepository;

    @Mock
    private SlackParticipantConsentRepository participantConsentRepository;

    @Mock
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Mock
    private SlackParticipantConsentService participantConsentService;

    @Mock
    private WorkspaceSummaryQuery workspaceSummaryQuery;

    @Mock
    private SlackPersonalContextGrantRepository grants;

    @Mock
    private AccountGenerations accounts;

    @Mock
    private AuthorityGenerations memberships;

    @Mock
    private BindingGenerations bindings;

    private SlackUserPreferencesService service;

    @BeforeEach
    void setUp() {
        service = new SlackUserPreferencesService(
                accountIdentityQuery,
                membershipQuery,
                gitProviderRegistry,
                connectionRepository,
                participantConsentRepository,
                monitoredChannelRepository,
                participantConsentService,
                workspaceSummaryQuery,
                grants,
                accounts,
                memberships,
                bindings,
                Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC));
        when(gitProviderRegistry.resolveProviderId("SLACK", SlackUserPreferencesService.SLACK_SERVER_URL))
                .thenReturn(SLACK_PROVIDER_ID);
    }

    @Test
    void listReturnsOnlyAccessibleSlackWorkspacesWithConsentState() {
        givenWorkspaceSummary();
        var slackLink = link(SLACK_PROVIDER_ID, "U1", "T1");
        var gitLabLink = link(7L, "42", null);
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID)).thenReturn(List.of(slackLink, gitLabLink));
        when(membershipQuery.membershipsForAccount(ACCOUNT_ID))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(
                        1L, "acme", "Hephaestus", AccountMembershipQuery.Role.MEMBER)));
        Connection visible = slackConnection(1L, "acme", "Hephaestus", "T1", "acme-slack");
        when(connectionRepository.findActive(1L, IntegrationKind.SLACK)).thenReturn(Optional.of(visible));
        when(participantConsentRepository.existsByWorkspaceIdAndSlackUserIdAndIngestionOptedOutTrue(1L, "U1"))
                .thenReturn(true);
        when(monitoredChannelRepository.countByWorkspaceIdAndConsentState(1L, ConsentState.ACTIVE))
                .thenReturn(3L);

        SlackUserPreferencesDTO dto = service.listForAccount(ACCOUNT_ID);

        assertThat(dto.workspaces()).singleElement().satisfies(workspace -> {
            assertThat(workspace.workspaceSlug()).isEqualTo("acme");
            assertThat(workspace.workspaceName()).isEqualTo("Hephaestus");
            assertThat(workspace.slackTeamId()).isEqualTo("T1");
            assertThat(workspace.slackTeamName()).isEqualTo("acme-slack");
            assertThat(workspace.channelMessagesAllowed()).isFalse();
            assertThat(workspace.activeMonitoredChannelCount()).isEqualTo(3L);
        });
    }

    @Test
    void updateOptOutRecordsDecisionAndErasesSlackPerson() {
        givenWorkspaceSummary();
        when(connectionRepository.findActive(1L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(slackConnection(1L, "acme", "Hephaestus", "T1", "acme-slack")));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(monitoredChannelRepository.countByWorkspaceIdAndConsentState(1L, ConsentState.ACTIVE))
                .thenReturn(1L);

        when(participantConsentService.recordChannelMessageOptOut(
                        eq(1L), eq("T1"), eq("U1"), eq(ACCOUNT_ID), any(Instant.class)))
                .thenReturn(true);

        SlackUserWorkspacePreferencesDTO dto = service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false);

        verify(participantConsentService)
                .recordChannelMessageOptOut(eq(1L), eq("T1"), eq("U1"), eq(ACCOUNT_ID), any(Instant.class));
        assertThat(dto.channelMessagesAllowed()).isFalse();
    }

    @Test
    void shouldAnswerWithTheStoredChoiceWhenALaterSlackChoiceKeepsItsPlace() {
        givenWorkspaceSummary();
        when(connectionRepository.findActive(1L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(slackConnection(1L, "acme", "Hephaestus", "T1", "acme-slack")));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(participantConsentService.recordChannelMessageOptOut(
                        eq(1L), eq("T1"), eq("U1"), eq(ACCOUNT_ID), any(Instant.class)))
                .thenReturn(false);
        when(participantConsentService.channelMessagesAllowed(1L, "U1")).thenReturn(true);

        SlackUserWorkspacePreferencesDTO dto = service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false);

        assertThat(dto.channelMessagesAllowed()).isTrue();
    }

    @Test
    void updateOptInDoesNotEraseData() {
        givenWorkspaceSummary();
        when(connectionRepository.findActive(1L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(slackConnection(1L, "acme", "Hephaestus", "T1", "acme-slack")));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));

        service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true);

        verify(participantConsentService).recordChannelMessageOptIn(eq(1L), eq("T1"), eq("U1"), any(Instant.class));
        verify(participantConsentService, never())
                .recordChannelMessageOptOut(anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void updateRejectsWorkspaceWithoutCurrentAccountSlackLink() {
        when(connectionRepository.findActive(1L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(slackConnection(1L, "acme", "Hephaestus", "T1", "acme-slack")));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U2", "T2")));

        assertThatThrownBy(() -> service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Slack account is not linked");
    }

    private static AccountIdentityQuery.IdentityView link(long providerId, String subject, @Nullable String teamId) {
        return new AccountIdentityQuery.IdentityView(1L, providerId, subject, teamId == null ? "" : teamId);
    }

    private void givenWorkspaceSummary() {
        when(workspaceSummaryQuery.findById(1L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceSummary(1L, "acme", "Hephaestus")));
    }

    private static Connection slackConnection(
            long workspaceId, String workspaceSlug, String workspaceName, String teamId, String teamName) {
        Workspace workspace = new Workspace();
        workspace.setId(workspaceId);
        workspace.setWorkspaceSlug(workspaceSlug);
        workspace.setDisplayName(workspaceName);
        Connection connection = new Connection(
                workspace,
                IntegrationKind.SLACK,
                teamId,
                new ConnectionConfig.SlackConfig(teamId, teamName, null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        ReflectionTestUtils.setField(connection, "id", 100L + workspaceId);
        connection.setDisplayName(teamName);
        return connection;
    }
}
