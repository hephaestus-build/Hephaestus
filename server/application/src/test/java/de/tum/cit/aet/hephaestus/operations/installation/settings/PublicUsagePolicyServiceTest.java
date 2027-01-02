package de.tum.cit.aet.hephaestus.operations.installation.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

class PublicUsagePolicyServiceTest extends BaseUnitTest {
    private static final OrganizationContext FIRST = new OrganizationContext(11L, "first.example", true);
    private static final OrganizationContext OTHER = new OrganizationContext(12L, "other.example", false);

    @Mock
    private PublicUsageChoiceRepository settings;

    @Mock
    private AccountIssuanceHolds accounts;

    @Test
    void shouldStayOffUntilTheConfigurationOrAnAdministratorTurnsItOn() {
        FIRST.bind().run(() -> {
            assertThat(new PublicUsagePolicyService(settings, accounts, mock(AuditLog.class), false).allowed())
                    .isFalse();
            var configured = new PublicUsagePolicyService(settings, accounts, mock(AuditLog.class), true);
            assertThat(configured.allowed()).isTrue();
            var row = new PublicUsageChoice();
            row.setOrganizationId(FIRST.id());
            when(settings.findById(FIRST.id())).thenReturn(Optional.of(row));
            row.setPublicUsageAllowed(false);
            assertThat(configured.allowed()).isFalse();
            when(settings.readPublicUsageAllowed()).thenReturn(false).thenReturn(null);
            assertThat(configured.policy()).isEqualTo(new PublicUsagePolicyDTO(false, true));
            assertThat(configured.policy()).isEqualTo(new PublicUsagePolicyDTO(true, false));
        });
    }

    @Test
    void shouldKeepTheLastKnownSwitchForPageLoadsWhenTheDatabaseCannotAnswer() {
        var policy = new PublicUsagePolicyService(settings, accounts, mock(AuditLog.class), false);
        when(settings.readPublicUsageAllowed())
                .thenReturn(true)
                .thenThrow(new DataAccessResourceFailureException("database down"));

        FIRST.bind().run(() -> {
            assertThat(policy.lastKnownAllowed()).isFalse();
            policy.refreshLastKnownAllowed();
            assertThat(policy.lastKnownAllowed()).isTrue();
            policy.refreshLastKnownAllowed();
            assertThat(policy.lastKnownAllowed()).isTrue();
        });
        OTHER.bind().run(() -> assertThat(policy.lastKnownAllowed()).isFalse());
    }

    @Test
    void shouldRefuseAChangeWhoseActorIsNoLongerActiveBeforeItLocksTheSettings() {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext("42", new String[0], "token"));
        try {
            var policy = new PublicUsagePolicyService(settings, accounts, mock(AuditLog.class), false);
            // The admin's account was erased while the request was on its way.
            when(accounts.holdActiveAccount(42L)).thenReturn(false);

            assertThatThrownBy(() -> policy.update(false)).isInstanceOf(AccessDeniedException.class);
            verify(accounts).holdActiveAccount(42L);
            verify(settings, never()).lockById(anyLong());
            verify(settings, never()).saveAndFlush(any());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
