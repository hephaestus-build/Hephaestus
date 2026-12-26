package de.tum.cit.aet.hephaestus.workspaces.instance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class PublicActivityPolicyServiceTest extends BaseUnitTest {
    @Mock
    private PublicActivityChoiceRepository choices;

    @Mock
    private AccountIssuanceHolds accounts;

    @Test
    void shouldUseTheConfiguredDefaultUntilAnAdministratorSetsAChoice() {
        var service = new PublicActivityPolicyService(choices, accounts, mock(AuditLog.class), false);
        assertThat(service.allowed()).isFalse();
        var configured = new PublicActivityPolicyService(choices, accounts, mock(AuditLog.class), true);
        assertThat(configured.allowed()).isTrue();
        var row = PublicActivityChoice.undecided();
        when(choices.findById(PublicActivityChoice.SINGLETON_ID)).thenReturn(Optional.of(row));
        assertThat(configured.allowed()).isTrue();
        row.setAllowed(false);
        assertThat(configured.allowed()).isFalse();
        row.setAllowed(true);
        assertThat(service.allowed()).isTrue();
    }
}
