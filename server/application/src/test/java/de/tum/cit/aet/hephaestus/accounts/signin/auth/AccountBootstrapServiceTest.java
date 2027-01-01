package de.tum.cit.aet.hephaestus.accounts.signin.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pins the break-glass {@code POST /auth/bootstrap-admin} contract: disabled when the token is unset
 * (404), forbidden on token mismatch (403), self-disabled when an admin already exists (409), and a
 * single audited promotion on success.
 */
class AccountBootstrapServiceTest extends BaseUnitTest {

    private static final String TOKEN = "break-glass-token-0123456789abcdef";

    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private final AuthEventWriter auditWriter = mock(AuthEventWriter.class);
    private final List<Object> notices = new ArrayList<>();

    private AccountBootstrapService serviceWithToken(String configuredToken) {
        AuthProperties props = mock(AuthProperties.class);
        when(props.bootstrapToken()).thenReturn(configuredToken);
        return new AccountBootstrapService(
                accountRepository, new AuthEventLogger(auditWriter, _ -> null), props, Clock.systemUTC(), notices::add);
    }

    private static void promote(AccountBootstrapService service, long account, String token) {
        new OrganizationContext(1, "first.example", true).bind().run(() -> service.bootstrapFirstAdmin(account, token));
    }

    @Test
    void shouldHideBootstrapOnAnotherOrganizationEvenWithTheRightToken() {
        var service = serviceWithToken(TOKEN);
        new OrganizationContext(2, "second.example", false)
                .bind()
                .run(() -> assertThatThrownBy(() -> service.bootstrapFirstAdmin(7L, TOKEN))
                        .isInstanceOfSatisfying(
                                ResponseStatusException.class,
                                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND)));
        verifyNoInteractions(accountRepository, auditWriter);
    }

    @Test
    void disabledWhenTokenBlank_returns404() {
        AccountBootstrapService service = serviceWithToken("");
        assertThatThrownBy(() -> promote(service, 1L, "anything"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verify(accountRepository, never()).promoteToFirstAdminIfNoneExists(anyLong(), anyBoolean());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void wrongToken_returns403_andDoesNotTouchTheDb() {
        AccountBootstrapService service = serviceWithToken(TOKEN);
        assertThatThrownBy(() -> promote(service, 1L, "wrong"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(accountRepository, never()).promoteToFirstAdminIfNoneExists(anyLong(), anyBoolean());
        verifyNoInteractions(auditWriter);
    }

    @Test
    void correctTokenButAdminExists_returns409() {
        AccountBootstrapService service = serviceWithToken(TOKEN);
        when(accountRepository.promoteToFirstAdminIfNoneExists(1L, true)).thenReturn(0); // self-disabled

        assertThatThrownBy(() -> promote(service, 1L, TOKEN))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(auditWriter);
    }

    @Test
    void correctTokenAndNoAdmin_promotesAndAudits() {
        AccountBootstrapService service = serviceWithToken(TOKEN);
        when(accountRepository.promoteToFirstAdminIfNoneExists(7L, true)).thenReturn(1);

        promote(service, 7L, TOKEN);

        ArgumentCaptor<AuthEventData> event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(auditWriter).write(event.capture());
        assertThat(event.getValue().type()).isEqualTo(AuthEvent.EventType.APP_ROLE_CHANGED);
        assertThat(event.getValue().details()).contains("bootstrap-token");
        assertThat(notices).isEmpty();
    }

    @Test
    void shouldNotifyARecoveryBootstrapAfterTheInstanceHasHadAnAdministrator() {
        AccountBootstrapService service = serviceWithToken(TOKEN);
        when(accountRepository.promoteToFirstAdminIfNoneExists(7L, false)).thenReturn(1);
        when(accountRepository.lockBootstrapAndCheckAdministratorHistory()).thenReturn(true);
        promote(service, 7L, TOKEN);
        assertThat(notices).singleElement().isInstanceOfSatisfying(RoleChangedEvent.class, change -> {
            assertThat(change.accountId()).isEqualTo(7L);
            assertThat(change.actorAccountId()).isEqualTo(7L);
            assertThat(change.role()).isEqualTo(RoleChangedEvent.Role.ADMIN);
        });
    }
}
