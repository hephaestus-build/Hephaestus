package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

class PublicAddressServiceTest extends BaseUnitTest {
    @Mock
    private PublicAddressRepository settings;

    @Mock
    private AccountIssuanceHolds accounts;

    @Mock
    private AuditLog audit;

    @Test
    void shouldRefuseADecisionWhoseActorIsNoLongerActiveBeforeItLocksTheSettings() {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext("42", new String[0], "token"));
        try {
            var urls = new PublicApiUrls(AuthPropertiesFixture.defaults());
            var addresses = new PublicAddressService(settings, urls, accounts, audit, Clock.systemUTC());
            // The admin's account was erased while the request was on its way.
            when(accounts.holdActiveAccount(42L)).thenReturn(false);

            assertThatThrownBy(() -> addresses.confirm(addresses.configuredAddress(), null))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(addresses::hold).isInstanceOf(AccessDeniedException.class);
            verify(accounts, times(2)).holdActiveAccount(42L);
            verifyNoInteractions(settings, audit);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
