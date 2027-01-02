package de.tum.cit.aet.hephaestus.operations.installation.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

class PublicUsagePolicyServiceTest extends BaseUnitTest {
    @Mock
    private PublicUsageChoiceRepository settings;

    @Mock
    private AccountIssuanceHolds accounts;

    private PublicUsagePolicyService policy(boolean configured) {
        return new PublicUsagePolicyService(settings, accounts, mock(AuditLog.class), configured);
    }

    @Test
    void shouldStayOffUntilTheConfigurationOrAnAdministratorTurnsItOn() {
        when(settings.readPublicUsageAllowed()).thenReturn(null, null, false, true);

        assertThat(policy(false).policy()).isEqualTo(new PublicUsagePolicyDTO(false, false));
        assertThat(policy(true).policy()).isEqualTo(new PublicUsagePolicyDTO(true, false));
        assertThat(policy(true).policy()).isEqualTo(new PublicUsagePolicyDTO(false, true));
        assertThat(policy(false).policy()).isEqualTo(new PublicUsagePolicyDTO(true, true));
    }

    @Test
    void shouldKeepTheLastKnownSwitchForPageLoadsWhenTheDatabaseCannotAnswer() {
        var policy = policy(false);
        when(settings.readPublicUsageAllowed())
                .thenReturn(true)
                .thenThrow(new DataAccessResourceFailureException("database down"));

        assertThat(policy.lastKnownAllowed()).isFalse();
        policy.refreshLastKnownAllowed();
        assertThat(policy.lastKnownAllowed()).isTrue();
        policy.refreshLastKnownAllowed();
        assertThat(policy.lastKnownAllowed()).isTrue();
    }

    @Test
    void shouldAnswerThatTheAuditTrailIsUnavailableWhenItCannotRecordTheChange() {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext("42", new String[0], "token"));
        try {
            when(accounts.holdActiveAccount(42L)).thenReturn(true);

            assertThatThrownBy(() -> policy(false).update(true))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void shouldRefuseAChangeWhoseActorIsNoLongerActiveBeforeItWritesTheChoice() {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext("42", new String[0], "token"));
        try {
            var policy = policy(false);
            // The admin's account was erased while the request was on its way.
            when(accounts.holdActiveAccount(42L)).thenReturn(false);

            assertThatThrownBy(() -> policy.update(false)).isInstanceOf(AccessDeniedException.class);
            verify(accounts).holdActiveAccount(42L);
            verifyNoInteractions(settings);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
