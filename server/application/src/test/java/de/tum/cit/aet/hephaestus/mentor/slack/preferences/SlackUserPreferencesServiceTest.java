package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.authority.spi.Hold;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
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
import java.util.OptionalLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.web.server.ResponseStatusException;

class SlackUserPreferencesServiceTest extends BaseUnitTest {

    private static final long ACCOUNT_ID = 10L;
    private static final WorkspaceConnectionRef ACTIVE =
            new WorkspaceConnectionRef(IntegrationKind.SLACK, 1L, null, 17L);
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

    @Mock
    private AccountGenerations accounts;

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
                bindings,
                accounts);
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
        whenActiveConnectionIsRead().thenReturn(Optional.of(visible));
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
    void shouldWithholdRevisionWhenAReplacementChangedTheDisplayNameBeforeTheGuard() {
        givenWorkspaceSummary();
        when(accounts.holdActive(ACCOUNT_ID)).thenReturn(new Hold.Held<>(1L));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(membershipQuery.membershipsForAccount(ACCOUNT_ID))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(
                        1L, "acme", "Hephaestus", AccountMembershipQuery.Role.MEMBER)));
        var replacement = new ConnectionQueries.ConnectionView(
                17L,
                IntegrationKind.SLACK,
                ConnectionState.ACTIVE,
                slackConnection().config(),
                "T1",
                "new-name");
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection())).thenReturn(Optional.of(replacement));
        when(bindings.holdActive(1L, 17L)).thenReturn(new Hold.Held<>(new BindingGenerations.ActiveBinding("T1", 2L)));

        assertThat(service.listForAccount(ACCOUNT_ID).workspaces().getFirst().bindingRevision())
                .isNull();
        var order = inOrder(accounts, accountIdentityQuery, connectionQueries, bindings, grants);
        order.verify(accounts).holdActive(ACCOUNT_ID);
        order.verify(accountIdentityQuery).activeLinksForAccount(ACCOUNT_ID);
        order.verify(connectionQueries).findReferenced(ACTIVE);
        order.verify(bindings).holdActive(1L, 17L);
        order.verify(connectionQueries).findReferenced(ACTIVE);
        order.verify(grants).findByWorkspaceIdAndAccountId(1L, ACCOUNT_ID);
    }

    @Test
    void shouldNotDisplayTheGrantOfAPreviousConnectionToTheSameTeam() {
        givenWorkspaceSummary();
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(membershipQuery.membershipsForAccount(ACCOUNT_ID))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(
                        1L, "acme", "Hephaestus", AccountMembershipQuery.Role.MEMBER)));
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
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
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(bindings.holdActive(1L, 17L)).thenReturn(Hold.missing());

        assertThatThrownBy(() -> service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true, "stale"))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(participantConsentService);
    }

    @Test
    void updateOptOutRecordsDecisionAndErasesSlackPerson() {
        givenWorkspaceSummary();
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(monitoredChannelRepository.countByWorkspaceIdAndSlackTeamIdAndConsentState(1L, "T1", ConsentState.ACTIVE))
                .thenReturn(1L);

        when(participantConsentService.recordChannelMessageOptOut(
                        eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class)))
                .thenReturn(List.of("U1"));

        WorkspaceSlackPreferencesDTO dto = service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false, null);

        verify(participantConsentService)
                .recordChannelMessageOptOut(eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class));
        assertThat(dto.channelMessagesAllowed()).isFalse();
        verifyNoInteractions(bindings);
    }

    @Test
    void shouldListAndRecordAnOptOutWhileTheDataOfARemovedConnectionWaits() {
        givenWorkspaceSummary();
        when(connectionQueries.findAwaitingErasure(1L, IntegrationKind.SLACK)).thenReturn(List.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(membershipQuery.membershipsForAccount(ACCOUNT_ID))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(
                        1L, "acme", "Hephaestus", AccountMembershipQuery.Role.MEMBER)));

        assertThat(service.listForAccount(ACCOUNT_ID).workspaces())
                .singleElement()
                .satisfies(workspace -> assertThat(workspace.removed()).isTrue());
        service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false, null);

        verify(participantConsentService)
                .recordChannelMessageOptOut(eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class));
        assertThatThrownBy(() -> service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Slack is not connected");
        verify(participantConsentService, never()).recordChannelMessageOptIn(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAnswerWithTheStoredChoiceWhenALaterSlackChoiceKeepsItsPlace() {
        givenWorkspaceSummary();
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));
        when(participantConsentService.recordChannelMessageOptOut(
                        eq(1L), eq("T1"), eq(List.of("U1")), eq(ACCOUNT_ID), any(Instant.class)))
                .thenReturn(List.of());
        when(participantConsentService.channelMessagesAllowed(1L, "U1")).thenReturn(true);

        WorkspaceSlackPreferencesDTO dto = service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false, null);

        assertThat(dto.channelMessagesAllowed()).isTrue();
    }

    @Test
    void updateOptInDoesNotEraseData() {
        givenWorkspaceSummary();
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U1", "T1")));

        when(bindings.holdActive(1L, 17L)).thenReturn(new Hold.Held<>(new BindingGenerations.ActiveBinding("T1", 1L)));
        when(accounts.active(ACCOUNT_ID)).thenReturn(OptionalLong.of(3L));
        when(accounts.holdLinked(ACCOUNT_ID, SLACK_PROVIDER_ID, "U1", "T1")).thenReturn(new Hold.Held<>(3L));
        String revision = SlackBindingRevision.of(
                1L, 17L, new BindingGenerations.ActiveBinding("T1", 1L), ACCOUNT_ID, 3L, "U1", List.of("U1"));
        service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true, revision);

        var order = inOrder(participantConsentService, accounts, accountIdentityQuery);
        order.verify(participantConsentService)
                .recordChannelMessageOptIn(eq(1L), eq("T1"), eq("U1"), any(Instant.class));
        order.verify(accounts).holdLinked(ACCOUNT_ID, SLACK_PROVIDER_ID, "U1", "T1");
        order.verify(accountIdentityQuery).activeLinksForAccount(ACCOUNT_ID);
        verify(participantConsentService, never())
                .recordChannelMessageOptOut(anyLong(), anyString(), anyList(), any(), any());
    }

    @Test
    void shouldAbortTheDecisionIfAnotherSlackLinkBecamePrimaryWhileWaitingForTheNativeIdentity() {
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
        var first = link(SLACK_PROVIDER_ID, "U1", "T1");
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(first))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U2", "T1"), first));
        var active = new BindingGenerations.ActiveBinding("T1", 1L);
        when(bindings.holdActive(1L, 17L)).thenReturn(new Hold.Held<>(active));
        when(accounts.active(ACCOUNT_ID)).thenReturn(OptionalLong.of(3L));
        when(accounts.holdLinked(ACCOUNT_ID, SLACK_PROVIDER_ID, "U1", "T1")).thenReturn(new Hold.Held<>(3L));
        String revision = SlackBindingRevision.of(1L, 17L, active, ACCOUNT_ID, 3L, "U1", List.of("U1"));

        assertThatThrownBy(() -> service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, true, revision))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        verify(participantConsentService, never()).recordChannelMessageOptIn(eq(1L), eq("T1"), eq("U2"), any());
    }

    @Test
    void updateRejectsWorkspaceWithoutCurrentAccountSlackLink() {
        whenActiveConnectionIsRead().thenReturn(Optional.of(slackConnection()));
        when(accountIdentityQuery.activeLinksForAccount(ACCOUNT_ID))
                .thenReturn(List.of(link(SLACK_PROVIDER_ID, "U2", "T2")));

        assertThatThrownBy(() -> service.updateChannelMessagesAllowed(1L, ACCOUNT_ID, false, null))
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

    private OngoingStubbing<Optional<ConnectionQueries.ConnectionView>> whenActiveConnectionIsRead() {
        when(connectionQueries.findActive(1L, IntegrationKind.SLACK))
                .thenReturn(Optional.of(new ConnectionQueries.ConnectionSnapshot(
                        ACTIVE.connectionId(), 0L, slackConnection().config())));
        return when(connectionQueries.findReferenced(ACTIVE));
    }

    private static ConnectionQueries.ConnectionView slackConnection() {
        return new ConnectionQueries.ConnectionView(
                17L,
                IntegrationKind.SLACK,
                ConnectionState.ACTIVE,
                new SlackConfig("T1", "acme-slack", null),
                "T1",
                "acme-slack");
    }
}
