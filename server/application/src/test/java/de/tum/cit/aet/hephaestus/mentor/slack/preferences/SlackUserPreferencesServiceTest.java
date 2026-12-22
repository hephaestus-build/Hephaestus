package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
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
    private ConnectionQueries connectionQueries;

    @Mock
    private BindingGenerations bindings;

    private SlackUserPreferencesService service;

    @BeforeEach
    void setUp() {
        service = new SlackUserPreferencesService(
                accountIdentityQuery,
                membershipQuery,
                gitProviderRegistry,
                participantConsentRepository,
                monitoredChannelRepository,
                participantConsentService,
                workspaceSummaryQuery,
                grants,
                connectionQueries,
                bindings);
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
        var visible = slackConnection();
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(visible));
        when(participantConsentRepository.existsByWorkspaceIdAndSlackUserIdAndIngestionOptedOutTrue(1L, "U1"))
                .thenReturn(true);
        when(monitoredChannelRepository.countByWorkspaceIdAndSlackTeamIdAndConsentState(1L, "T1", ConsentState.ACTIVE))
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
    void shouldNotDisplayTheGrantOfAPreviousConnectionToTheSameTeam() {
        givenWorkspaceSummary();
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(membershipQuery.membershipsForAccount(ACCOUNT_ID))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(
                        1L, "acme", "Hephaestus", AccountMembershipQuery.Role.MEMBER)));
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(slackConnection()));
        var old = mock(SlackPersonalContextGrant.class);
        when(old.getTermsVersion()).thenReturn(SlackPersonalContextGrant.TERMS_VERSION);
        when(old.getTeamId()).thenReturn("T1");
        when(old.getSlackUserId()).thenReturn("U1");
        when(old.getConnectionId()).thenReturn(16L);
        when(grants.findByWorkspaceIdAndAccountId(1L, ACCOUNT_ID)).thenReturn(List.of(old));

        var personal =
                service.listForAccount(ACCOUNT_ID).workspaces().getFirst().personalContext();
        assertThat(personal.granted()).isFalse();
        assertThat(personal.grantedAt()).isNull();
    }

    @Test
    void shouldRefuseAChoiceWhenTheBindingChangesBeforeTheWrite() {
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(bindings.holdActive(1L, 17L)).thenReturn(Hold.missing());

        assertThatThrownBy(() -> service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(participantConsentService);
    }

    @Test
    void updateOptOutRecordsDecisionAndErasesSlackPerson() {
        givenWorkspaceSummary();
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(monitoredChannelRepository.countByWorkspaceIdAndSlackTeamIdAndConsentState(1L, "T1", ConsentState.ACTIVE))
                .thenReturn(1L);

        when(participantConsentService.recordChannelMessageOptOut(
                        eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class)))
                .thenReturn(List.of("U1"));

        SlackUserWorkspacePreferencesDTO dto = service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false);

        verify(participantConsentService)
                .recordChannelMessageOptOut(eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class));
        assertThat(dto.channelMessagesAllowed()).isFalse();
        verifyNoInteractions(bindings);
    }

    @Test
    void shouldAnswerWithTheStoredChoiceWhenALaterSlackChoiceKeepsItsPlace() {
        givenWorkspaceSummary();
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(participantConsentService.recordChannelMessageOptOut(
                        eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class)))
                .thenReturn(List.of());
        when(participantConsentService.channelMessagesAllowed(1L, "U1")).thenReturn(true);

        SlackUserWorkspacePreferencesDTO dto = service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false);

        assertThat(dto.channelMessagesAllowed()).isTrue();
    }

    @Test
    void updateOptInDoesNotEraseData() {
        givenWorkspaceSummary();
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));

        when(bindings.holdActive(1L, 17L)).thenReturn(new Hold.Held<>(new BindingGenerations.ActiveBinding("T1", 1L)));
        service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true);

        verify(participantConsentService).recordChannelMessageOptIn(eq(1L), eq("T1"), eq("U1"), any(Instant.class));
        verify(participantConsentService, never())
                .recordChannelMessageOptOut(anyLong(), anyString(), anyList(), any(), any());
    }

    @Test
    void updateRejectsWorkspaceWithoutCurrentAccountSlackLink() {
        when(connectionQueries.findReferenced(new IntegrationRef(IntegrationKind.SLACK, 1L, null)))
                .thenReturn(Optional.of(slackConnection()));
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

    private static ConnectionQueries.ConnectionView slackConnection() {
        return new ConnectionQueries.ConnectionView(
                17L,
                IntegrationKind.SLACK,
                IntegrationState.ACTIVE,
                new ConnectionConfig.SlackConfig("T1", "acme-slack", null, Set.of()),
                "T1",
                "acme-slack");
    }
}
