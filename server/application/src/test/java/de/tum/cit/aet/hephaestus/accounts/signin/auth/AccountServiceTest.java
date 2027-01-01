package de.tum.cit.aet.hephaestus.accounts.signin.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountDeletionRequestedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.identities.LinkedIntegrationRows;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AuthIntentCookie;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.SignInProviders;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AccountServiceTest extends BaseUnitTest {

    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private final IdentityRepository identityRepository = mock(IdentityRepository.class);
    private final SessionRevocation sessionRevocation = mock(SessionRevocation.class);
    private final AuthEventWriter auditWriter = mock(AuthEventWriter.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final SignInProviders signInProviders = mock(SignInProviders.class);
    private final LoginProviderRepository loginProviders = mock(LoginProviderRepository.class);
    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private AccountService service;

    @BeforeEach
    void setUp() {
        lenient().when(providers.providerTypeName(anyLong())).thenReturn("GITHUB");
        lenient().when(signInProviders.identityServerIds()).thenReturn(Set.of(100L));
        service = new AccountService(
                accountRepository,
                identityRepository,
                mock(LinkedIntegrationRows.class),
                sessionRevocation,
                new AuthEventLogger(auditWriter, _ -> null),
                eventPublisher,
                clock,
                providers,
                journal,
                loginProviders,
                signInProviders,
                mock(AuthIntentCookie.class),
                mock(IssuedJwtRepository.class));
    }

    private static Identity link(long id, long gitServerId) {
        // Real owned entity, not a mock: stubbing getId()/getServerId() would test the stub, not
        // the service, and couple to getter names. Identity is @NoArgsConstructor + @Setter.
        Identity il = new Identity();
        il.setId(id);
        il.setServerId(gitServerId);
        return il;
    }

    @Test
    void shouldDisableSecondaryIdentityAndRetainItsKeyWhenItIsDisconnected() {
        when(signInProviders.identityServerIds()).thenReturn(Set.of(100L, 101L));
        List<Identity> active = List.of(link(10L, 100L), link(11L, 101L));
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(active);

        service.unlinkIdentity(1L, 10L);

        assertThat(active.getFirst().getDisabledAt()).isEqualTo(clock.instant());
        verify(identityRepository).saveAndFlush(active.getFirst());
        verify(eventPublisher)
                .publishEvent(new AccountSecurityChangedEvent(
                        1L, AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED, clock.instant()));
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.IDENTITY_UNLINKED);
        assertThat(event.getValue().actingAccountId()).isNull();
    }

    @Test
    void cannotUnlinkTheOnlyRemainingIdentity() {
        List<Identity> active = List.of(link(10L, 100L));
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(active);

        assertThatThrownBy(() -> service.unlinkIdentity(1L, 10L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(identityRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void unlinkingAnIdentityTheAccountDoesNotOwnIs404() {
        List<Identity> active = List.of(link(10L, 100L), link(11L, 101L));
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(active);

        assertThatThrownBy(() -> service.unlinkIdentity(1L, 999L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        verify(identityRepository, never()).saveAndFlush(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void shouldRefuseToDisconnectTheOnlySignInIdentityWhenSlackRemainsConnected() {
        var github = link(10L, 100L);
        var slack = link(11L, 101L);
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(List.of(github, slack));
        assertThatThrownBy(() -> service.unlinkIdentity(1L, 10L)).isInstanceOf(ResponseStatusException.class);
        assertThat(github.getDisabledAt()).isNull();
    }

    @Test
    void shouldNameTheLastSignInMethodWhenAnotherAccountRemainsConnected() {
        var github = link(10L, 100L);
        var slack = link(11L, 101L);
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(List.of(github, slack));

        assertThatThrownBy(() -> service.unlinkIdentity(1L, 10L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getReason()).contains("no other account to sign in with"));
    }

    @Test
    void shouldRefuseToDisconnectTheOnlySignInIdentityWhenItsProviderIsTurnedOff() {
        var turnedOff = link(11L, 101L);
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(List.of(turnedOff));

        assertThatThrownBy(() -> service.unlinkIdentity(1L, 11L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(turnedOff.getDisabledAt()).isNull();
    }

    @Test
    void workspaceGitHubCanLeaveButNeverReplacesTheOrganizationSignIn() {
        var organization = link(10L, 100L);
        var workspace = link(11L, 101L);
        when(providers.workspaceOnly(101L)).thenReturn(true);
        assertThat(service.disconnectableIdentities(List.of(organization, workspace)))
                .containsExactly(11L);
    }

    @Test
    void shouldDisconnectSlackWhileASignInIdentityRemains() {
        var github = link(10L, 100L);
        var slack = link(11L, 101L);
        when(providers.providerTypeName(101L)).thenReturn("SLACK");
        when(identityRepository.findActiveByAccountIdForUpdate(1L)).thenReturn(List.of(github, slack));

        service.unlinkIdentity(1L, 11L);

        assertThat(slack.getDisabledAt()).isEqualTo(clock.instant());
        assertThat(github.getDisabledAt()).isNull();
    }

    private Account accountWithRole(long id, Account.AppRole role) {
        Account account = new Account();
        account.setId(id);
        account.setAppRole(role);
        when(accountRepository.findById(id)).thenReturn(Optional.of(account));
        return account;
    }

    @Test
    void grantingAdminToAUserPersistsAndAuditsWithoutAnyLockoutCheck() {
        Account account = accountWithRole(2L, Account.AppRole.USER);

        service.adminSetRole(2L, "APP_ADMIN", 1L);

        assertThat(account.getAppRole()).isEqualTo(Account.AppRole.APP_ADMIN);
        ArgumentCaptor<RoleChangedEvent> change = ArgumentCaptor.forClass(RoleChangedEvent.class);
        verify(eventPublisher).publishEvent(change.capture());
        assertThat(change.getValue())
                .usingRecursiveComparison()
                .ignoringFields("changeId")
                .isEqualTo(RoleChangedEvent.instanceAdmin(2L, false, true, 1L, clock.instant()));
        verify(accountRepository).save(account);
        // Dedicated APP_ROLE_CHANGED type so the most security-sensitive mutation stays queryable
        // on
        // the indexed event_type column.
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.APP_ROLE_CHANGED);
        assertThat(event.getValue().details()).contains("\"from\":\"USER\"", "\"to\":\"APP_ADMIN\"");
        verify(accountRepository, never()).lockTargetAndActiveAdmins(anyLong());
        // Promotion does NOT revoke sessions — the new role is picked up on the next silent
        // refresh,
        // so the user is not forced to re-login.
        verify(sessionRevocation, never()).revokeAccount(anyLong(), any(), any(), any());
    }

    @Test
    void demotingAnotherAdminSucceedsWhileMoreAdminsRemain() {
        Account account = accountWithRole(2L, Account.AppRole.APP_ADMIN);
        when(accountRepository.lockTargetAndActiveAdmins(2L)).thenReturn(List.of(1L, 2L));

        service.adminSetRole(2L, "USER", 1L);

        assertThat(account.getAppRole()).isEqualTo(Account.AppRole.USER);
        verify(accountRepository).save(account);
        verify(auditWriter).write(any());
        // Demotion revokes the stripped admin's live sessions so app_admin authority can't outlive
        // the
        // role change for the token's TTL.
        verify(sessionRevocation).revokeAccount(2L, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
    }

    @Test
    void shouldNotPublishSecurityChangeWhenRoleIsUnchanged() {
        accountWithRole(2L, Account.AppRole.USER);
        when(accountRepository.lockTargetAndActiveAdmins(2L)).thenReturn(List.of(2L));
        service.adminSetRole(2L, "USER", 1L);
        verifyNoInteractions(eventPublisher, auditWriter);
        verify(accountRepository, never()).save(any());
    }

    /** A restore recovery can block such an account. An unblock makes it unclaimed again, which allows no role. */
    @Test
    void anAccountThatNobodySignedInToCannotBecomeAnAdmin() {
        accountWithRole(2L, Account.AppRole.USER);
        when(accountRepository.neverClaimed(2L)).thenReturn(true);

        assertThatThrownBy(() -> service.adminSetRole(2L, "APP_ADMIN", 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(accountRepository, never()).save(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void unknownRoleIsRejectedWithoutSavingOrAuditing() {
        accountWithRole(2L, Account.AppRole.USER);

        assertThatThrownBy(() -> service.adminSetRole(2L, "BOGUS", 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        verify(accountRepository, never()).save(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void cannotRevokeYourOwnAdmin() {
        accountWithRole(1L, Account.AppRole.APP_ADMIN);
        when(accountRepository.lockTargetAndActiveAdmins(1L)).thenReturn(List.of(1L));

        assertThatThrownBy(() -> service.adminSetRole(1L, "USER", 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(accountRepository, never()).save(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void cannotRevokeTheLastRemainingActiveAdmin() {
        accountWithRole(2L, Account.AppRole.APP_ADMIN);
        when(accountRepository.lockTargetAndActiveAdmins(2L)).thenReturn(List.of(2L));

        assertThatThrownBy(() -> service.adminSetRole(2L, "USER", 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(accountRepository, never()).save(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void softDeleteMarksDeletingRevokesAllSessionsAndAuditsAccountDeleted() {
        Account account = accountWithRole(2L, Account.AppRole.USER);

        service.softDelete(2L);

        assertThat(account.getStatus()).isEqualTo(Account.Status.DELETING);
        assertThat(account.getDeletedAt()).isEqualTo(clock.instant());
        verify(accountRepository).save(account);
        verify(sessionRevocation).revokeAccount(2L, IssuedJwt.RevokedReason.ACCOUNT_DELETED, null, null);
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.ACCOUNT_DELETED);
        assertThat(event.getValue().accountId()).isEqualTo(2L);
        // Self-service deletion: the victim acted, so no separate operator is attributed.
        assertThat(event.getValue().actingAccountId()).isNull();
        // The purge follows the commit at once; there is no waiting period.
        verify(eventPublisher).publishEvent(new AccountDeletionRequestedEvent(2L));
        assertThat(journal.facts())
                .containsExactly(
                        new RecordingPrivacyJournal.Fact(PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", 2L)));
    }

    @Test
    void softDeleteIsIdempotentForAnAlreadyDeletingAccount() {
        Account account = accountWithRole(2L, Account.AppRole.USER);
        Instant deletedAt = Instant.parse("2025-12-01T00:00:00Z");
        account.startDeletion(deletedAt);

        service.softDelete(2L);

        assertThat(account.getDeletedAt()).isEqualTo(deletedAt);
        verify(accountRepository, never()).save(any());
        verify(sessionRevocation, never()).revokeAccount(anyLong(), any(), any(), any());
        verifyNoInteractions(auditWriter, eventPublisher);
        assertThat(journal.facts()).isEmpty();
    }

    @Test
    void adminRevokeAllSessionsRevokesAndAuditsJwtRevokedWithAttribution() {
        accountWithRole(2L, Account.AppRole.USER); // requireById target exists
        when(sessionRevocation.revokeAccount(2L, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null))
                .thenReturn(3);

        int revoked = service.adminRevokeAllSessions(2L, 1L);

        assertThat(revoked).isEqualTo(3);
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.JWT_REVOKED);
        assertThat(event.getValue().accountId()).isEqualTo(2L);
        assertThat(event.getValue().actingAccountId()).isEqualTo(1L);
        assertThat(event.getValue().details()).contains("ADMIN_REVOKE", "\"count\":3");
    }

    @Test
    void shouldRevokeSessionsAndAuditWhenAnAdminBlocksAnAccount() {
        Account account = accountWithRole(2L, Account.AppRole.USER);

        service.adminSetStatus(2L, Account.Status.BLOCKED, 1L);

        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.ACCOUNT_SUSPENDED, Map.of("accountId", 2L)));
        assertThat(account.getStatus()).isEqualTo(Account.Status.BLOCKED);
        verify(accountRepository).save(account);
        verify(sessionRevocation).lockAccount(2L);
        verify(sessionRevocation).revokeAccount(2L, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.ACCOUNT_STATUS_CHANGED);
        assertThat(event.getValue().actingAccountId()).isEqualTo(1L);
        assertThat(event.getValue().details()).contains("\"from\":\"ACTIVE\"", "\"to\":\"BLOCKED\"");
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void shouldNotifyTheAccountWhenAnAdminUnblocksIt() {
        Account account = accountWithRole(2L, Account.AppRole.USER);
        account.block();

        service.adminSetStatus(2L, Account.Status.ACTIVE, 1L);

        assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
        verify(sessionRevocation, never()).revokeAccount(anyLong(), any(), any(), any());
        verify(eventPublisher)
                .publishEvent(new AccountSecurityChangedEvent(
                        2L, AccountSecurityChangedEvent.Kind.ACCOUNT_UNBLOCKED, clock.instant()));
        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().details()).contains("\"from\":\"BLOCKED\"", "\"to\":\"ACTIVE\"");
    }

    @ParameterizedTest
    @CsvSource({"APP_ADMIN, false", "USER, true", "APP_ADMIN, true"})
    void shouldRequireRemovingAdministratorRolesBeforeBlockingOrErasing(
            Account.AppRole role, boolean organizationAdmin) {
        var account = accountWithRole(2L, role);
        account.setOrganizationAdmin(organizationAdmin);

        assertThatThrownBy(() -> service.adminSetStatus(2L, Account.Status.BLOCKED, 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> service.softDelete(2L)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.startErasure(2L)).isInstanceOf(ResponseStatusException.class);
        assertThat(account.getStatus()).isEqualTo(Account.Status.ACTIVE);
        verify(accountRepository, never()).startErasure(2L);
        verify(accountRepository, never()).save(any());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void shouldAppointAndRemoveAnOrganizationAdminWithoutChangingTheInstanceRole() {
        var target = accountWithRole(2L, Account.AppRole.USER);
        when(accountRepository.lockOrganizationAdministrators(2, 1)).thenReturn(List.of(1L, 2L));
        when(accountRepository.lockActiveRoleForShare(1L)).thenReturn(Optional.of("APP_ADMIN"));
        when(auditWriter.writeNowInCurrentTransaction(any())).thenReturn(true);
        service.setOrganizationAdmin(2, true, 1);
        service.setOrganizationAdmin(2, true, 1);
        assertThat(target.isOrganizationAdmin()).isTrue();
        assertThat(target.getAppRole()).isEqualTo(Account.AppRole.USER);
        assertThatThrownBy(() -> service.setOrganizationAdmin(2, false, 1))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(target.isOrganizationAdmin()).isTrue();
        when(accountRepository.existsByOrganizationAdminTrueAndStatusAndIdNot(Account.Status.ACTIVE, 2))
                .thenReturn(true);
        service.setOrganizationAdmin(2, false, 1);
        service.setOrganizationAdmin(2, false, 1);
        assertThat(target.isOrganizationAdmin()).isFalse();
        verify(sessionRevocation).revokeAccount(2L, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
        var event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter, Mockito.times(2)).writeNowInCurrentTransaction(event.capture());
        assertThat(event.getAllValues())
                .extracting(AuthEventData::type)
                .containsOnly(AuthEvent.EventType.ORGANIZATION_ROLE_CHANGED);
    }

    @Test
    void shouldFailTheRoleTransactionIfTheAuditCannotBeStored() {
        accountWithRole(2L, Account.AppRole.USER);
        when(accountRepository.lockOrganizationAdministrators(2, 1)).thenReturn(List.of(1L, 2L));
        when(accountRepository.lockActiveRoleForShare(1L)).thenReturn(Optional.of("APP_ADMIN"));
        when(auditWriter.writeNowInCurrentTransaction(any())).thenReturn(false);
        assertThatThrownBy(() -> service.setOrganizationAdmin(2, true, 1))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void shouldRefuseAStaleInstanceRoleBeforeReadingTheTarget() {
        when(accountRepository.lockOrganizationAdministrators(2, 1)).thenReturn(List.of(1L, 2L));
        when(accountRepository.lockActiveRoleForShare(1L)).thenReturn(Optional.of("USER"));
        assertThatThrownBy(() -> service.setOrganizationAdmin(2, true, 1))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(accountRepository, never()).findById(2L);
        verifyNoInteractions(auditWriter, sessionRevocation);
    }

    @Test
    void shouldRefuseToBlockTheActingAdmin() {
        accountWithRole(1L, Account.AppRole.APP_ADMIN);

        assertThatThrownBy(() -> service.adminSetStatus(1L, Account.Status.BLOCKED, 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(auditWriter);
    }

    @Test
    void shouldRefuseAStatusThatIsNotBlockOrUnblock() {
        assertThatThrownBy(() -> service.adminSetStatus(2L, Account.Status.DELETED, 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verifyNoInteractions(sessionRevocation, auditWriter);
    }

    @ParameterizedTest
    @CsvSource({
        "UNCLAIMED, ACTIVE", "UNCLAIMED, BLOCKED",
        "DELETING, ACTIVE", "DELETING, BLOCKED",
        "DELETED, ACTIVE", "DELETED, BLOCKED"
    })
    void shouldRefuseAdminStatusChangesOutsideTheActiveAndBlockedStates(
            Account.Status previous, Account.Status requested) {
        Account account = AccountFixtures.withStatus("Account 2", previous);
        account.setId(2L);
        when(accountRepository.findById(2L)).thenReturn(Optional.of(account));

        assertThatThrownBy(() -> service.adminSetStatus(2L, requested, 1L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(accountRepository, never()).save(any());
        assertThat(account.getStatus()).isEqualTo(previous);
        verifyNoInteractions(auditWriter, eventPublisher);
    }

    @Test
    void shouldChangeNothingWhenTheAccountIsAlreadyBlocked() {
        Account account = accountWithRole(2L, Account.AppRole.USER);
        account.block();

        service.adminSetStatus(2L, Account.Status.BLOCKED, 1L);

        verify(accountRepository, never()).save(any());
        verifyNoInteractions(auditWriter, eventPublisher);
    }
}
