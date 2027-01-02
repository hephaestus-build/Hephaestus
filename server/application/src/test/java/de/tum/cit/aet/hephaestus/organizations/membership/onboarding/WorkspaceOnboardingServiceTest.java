package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiReadiness;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceAiAvailability;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class WorkspaceOnboardingServiceTest extends BaseUnitTest {
    @Mock
    private WorkspaceRepository workspaces;

    @Mock
    private WorkspaceOnboardingSettingsRepository settings;

    @Mock
    private MembershipRepository members;

    @Mock
    private People people;

    @Mock
    private AccountDirectory choices;

    @Mock
    private AccountMembershipQuery memberships;

    @Mock
    private WorkspaceOnboardingLinks links;

    @Mock
    private ConnectionPeople connections;

    @Mock
    private WorkspaceAiAvailability availability;

    @Mock
    private MemberAiReadiness aiReadiness;

    @Mock
    private AuditLog audit;

    private static final Instant NOW = Instant.parse("2026-09-01T12:00:00Z");
    private final Map<Long, Account> savedChoices = new HashMap<>();
    private static final WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO OPEN_SLACK =
            new WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO(
                    9L, "Slack", "slack", "Team", true, true, false, ProviderReference.UNAVAILABLE);
    private static final WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO UNAVAILABLE_SLACK =
            new WorkspaceOnboardingDTO.WorkspaceOnboardingLinkDTO(
                    9L, "Slack", null, null, true, false, false, ProviderReference.UNAVAILABLE);
    private final WorkspaceContext context =
            new WorkspaceContext(1L, "engineering", "Engineering", null, null, Set.of());
    private WorkspaceOnboardingService service;

    @BeforeEach
    void setUp() {
        service = new WorkspaceOnboardingService(
                workspaces,
                settings,
                members,
                people,
                choices,
                memberships,
                links,
                connections,
                availability,
                aiReadiness,
                audit);
        lenient().when(people.find(anyLong())).thenAnswer(invocation -> {
            var row = savedChoices.get(invocation.<Long>getArgument(0));
            return row == null
                    ? Optional.empty()
                    : Optional.of(new People.AccountView(
                            Objects.requireNonNull(row.getId()),
                            row.getStatus(),
                            row.getDisplayName(),
                            row.getAiChoice(),
                            row.getAiChoiceAt(),
                            row.isFeedbackDeliveryEnabled()));
        });
        lenient()
                .doAnswer(invocation -> {
                    long id = invocation.getArgument(0);
                    var row = savedChoices.computeIfAbsent(id, key -> {
                        var account = new Account("Developer");
                        account.setId(key);
                        return account;
                    });
                    row.setAiChoice(invocation.getArgument(1));
                    row.setAiChoiceAt(NOW);
                    return null;
                })
                .when(choices)
                .setAiChoice(anyLong(), any(), any());
    }

    private Workspace member() {
        var account = new Account("Onboarding developer");
        account.setId(10L);
        savedChoices.putIfAbsent(10L, account);
        var workspace = new Workspace();
        workspace.setId(1L);
        lenient().when(workspaces.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        when(memberships.membershipsForAccount(10L))
                .thenReturn(List.of(new AccountMembershipQuery.MembershipView(
                        1L, "engineering", "Engineering", AccountMembershipQuery.Role.MEMBER)));
        var membership = new Membership();
        membership.setWorkspace(workspace);
        lenient().when(members.findByWorkspace_IdAndId_AccountId(1L, 10L)).thenReturn(Optional.of(membership));
        return workspace;
    }

    private WorkspaceOnboardingSettings enabledPolicy() {
        var policy = new WorkspaceOnboardingSettings();
        policy.setWorkspaceId(1L);
        policy.setEnabled(true);
        policy.setRevision(3);
        when(settings.findByWorkspaceId(1L)).thenReturn(Optional.of(policy));
        return policy;
    }

    @Test
    void shouldAskForAiSetupAtRevisionZeroUntilTheMemberSawIt() {
        member();
        var policy = enabledPolicy();
        policy.setRevision(0);
        var membership = new Membership();

        when(members.findByWorkspace_IdAndId_AccountId(1L, 10L)).thenReturn(Optional.of(membership));
        when(links.options(1L, 10L, List.of())).thenReturn(List.of(OPEN_SLACK));
        assertThat(service.state(context, 10L).needsSetup()).isTrue();
        chose(AiChoice.NO_AI);
        assertThat(service.state(context, 10L).needsSetup()).isTrue();
        membership.setOnboardingSeenRevision(0L);
        assertThat(service.state(context, 10L).needsSetup()).isFalse();
    }

    private Account chose(AiChoice choice) {
        var row = new Account("Choice developer");
        row.setId(10L);
        row.setAiChoice(choice);
        row.setAiChoiceAt(NOW.minusSeconds(60));
        savedChoices.put(10L, row);
        return row;
    }

    private Membership seen(Workspace workspace, long revision) {
        var row = new Membership();
        row.setWorkspace(workspace);
        row.setOnboardingSeenRevision(revision);
        when(members.findByWorkspace_IdAndId_AccountId(1L, 10L)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void shouldRejectPublicReadersWithoutActualMembership() {
        assertThatThrownBy(() -> service.state(context, 10L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(settings, members, people, choices, links, availability);
    }

    @Test
    void shouldShowFirstVisitWithoutPreselectingAi() {
        member();
        enabledPolicy();
        var result = service.state(context, 10L);
        assertThat(result.needsSetup()).isTrue();
        assertThat(result.aiChoice()).isNull();
        verify(members, never()).save(any());
        verify(choices, never()).setAiChoice(anyLong(), any(), any());
    }

    @Test
    void shouldSaveTheChoiceOnTheAccountEvenWhenRequiredAccountIsUnavailable() {
        member();
        enabledPolicy();
        when(connections.requiredLinks(1L)).thenReturn(List.of(9L));
        when(links.options(1L, 10L, List.of(9L))).thenReturn(List.of(UNAVAILABLE_SLACK));
        var result = service.choose(context, 10L, AiChoice.NO_AI, "2026-12-23");
        verify(choices).setAiChoice(10L, AiChoice.NO_AI, "2026-12-23");
        var savedAccount = Objects.requireNonNull(savedChoices.get(10L));
        assertThat(savedAccount.getAiChoiceAt()).isEqualTo(NOW);
        // The page reads the answer back the same way every other workspace will.
        assertThat(result.aiChoice()).isEqualTo(AiChoice.NO_AI);
        verify(members, never()).save(any());
    }

    @Test
    void shouldAnswerTheAccountEndpointWithoutWorkspaceModelInventory() {
        var unanswered = service.accountChoice(10L);
        assertThat(unanswered.choice()).isNull();
        assertThat(unanswered.updatedAt()).isNull();
        var result = service.chooseForAccount(10L, AiChoice.CLOUD, "2026-12-23");
        assertThat(result.choice()).isEqualTo(AiChoice.CLOUD);
        assertThat(result.updatedAt()).isEqualTo(NOW);
        verifyNoInteractions(availability, settings, members);
    }

    @Test
    void shouldNotTreatSkipAsAnAnswer() {
        member();
        enabledPolicy();
        when(members.markOnboardingSeen(1L, 10L, 3)).thenReturn(1);
        var result = service.dismiss(context, 10L);
        assertThat(result.needsSetup()).isFalse();
        verify(choices, never()).setAiChoice(anyLong(), any(), any());
        assertThat(result.aiChoice()).isNull();
    }

    @Test
    void shouldAcceptAChoiceNoBindingCoversYet() {
        member();
        enabledPolicy();
        when(availability.options(1L))
                .thenReturn(List.of(
                        new WorkspaceAiAvailability.Option(AiChoice.IN_HOUSE_ONLY, false, false, List.of()),
                        new WorkspaceAiAvailability.Option(AiChoice.CLOUD, true, true, List.of())));
        var result = service.choose(context, 10L, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        verify(choices).setAiChoice(10L, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        assertThat(result.aiOptions())
                .filteredOn(option -> option.choice() == AiChoice.IN_HOUSE_ONLY)
                .allSatisfy(option -> {
                    assertThat(option.practiceReviewsReady()).isFalse();
                    assertThat(option.conversationReady()).isFalse();
                });
    }

    @Test
    void shouldNotAskAgainInAnotherWorkspaceOnceTheAccountHasAnswered() {
        member();
        enabledPolicy();
        chose(AiChoice.CLOUD);
        var result = service.state(context, 10L);
        assertThat(result.needsSetup()).isFalse();
        assertThat(result.aiChoice()).isEqualTo(AiChoice.CLOUD);
        verify(members, never()).save(any());
    }

    @Test
    void shouldStillAskForARequiredAccountLinkWhenTheChoiceIsAlreadyMade() {
        member();
        enabledPolicy();
        when(connections.requiredLinks(1L)).thenReturn(List.of(9L));
        chose(AiChoice.CLOUD);
        when(links.options(1L, 10L, List.of(9L))).thenReturn(List.of(OPEN_SLACK));
        assertThat(service.state(context, 10L).needsSetup()).isTrue();
        when(links.options(1L, 10L, List.of(9L))).thenReturn(List.of(UNAVAILABLE_SLACK));
        assertThat(service.state(context, 10L).needsSetup()).isFalse();
    }

    @Test
    void shouldReturnAfterASkipOnlyOnceTheOwnerChangedTheSetup() {
        var workspace = member();
        enabledPolicy();
        when(connections.requiredLinks(1L)).thenReturn(List.of(9L));
        chose(AiChoice.CLOUD);
        when(links.options(1L, 10L, List.of(9L))).thenReturn(List.of(OPEN_SLACK));
        var row = seen(workspace, 3);
        assertThat(service.state(context, 10L).needsSetup()).isFalse();
        row.setOnboardingSeenRevision(2L);
        assertThat(service.state(context, 10L).needsSetup()).isTrue();
    }

    @Test
    void shouldReturnAfterASkipWithoutAnAnswerOnlyOnceTheOwnerChangedTheSetup() {
        var workspace = member();
        enabledPolicy();
        var row = seen(workspace, 3);
        assertThat(service.state(context, 10L).needsSetup()).isFalse();
        row.setOnboardingSeenRevision(1L);
        assertThat(service.state(context, 10L).needsSetup()).isTrue();
    }

    @Test
    void shouldNeverShowTheSetupPageWhenTheOwnerTurnedItOff() {
        member();
        var policy = enabledPolicy();
        policy.setEnabled(false);
        assertThat(service.state(context, 10L).needsSetup()).isFalse();
        service.dismiss(context, 10L);
        verify(members, never()).markOnboardingSeen(anyLong(), anyLong(), anyLong());
    }

    @Test
    void shouldShowTheSetupPageAgainOnlyWhenWhatItAsksChanged() {
        var workspace = new Workspace();
        workspace.setId(1L);
        when(workspaces.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        enabledPolicy();
        when(links.options(1L, 10L, List.of())).thenReturn(List.of(OPEN_SLACK));
        when(connections.requireLinks(1L, List.of(9L))).thenReturn(true, false);

        assertThat(service.configure(context, 10L, new WorkspaceOnboardingSettingsDTO(true, 3, List.of(9L)))
                        .revision())
                .isEqualTo(4);
        assertThat(service.configure(context, 10L, new WorkspaceOnboardingSettingsDTO(true, 4, List.of(9L)))
                        .revision())
                .isEqualTo(4);
    }

    @Test
    void shouldHideTheSetupPageWhenTheOwnerTurnsItOff() {
        var workspace = new Workspace();
        workspace.setId(1L);
        when(workspaces.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        var policy = enabledPolicy();

        var result = service.configure(context, 10L, new WorkspaceOnboardingSettingsDTO(false, 3, List.of()));

        assertThat(policy.isEnabled()).isFalse();
        assertThat(result.enabled()).isFalse();
        assertThat(result.revision()).isEqualTo(4);
        verify(audit).record(any());
    }
}
