package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A restored erasure marks the account through Accounts, and only once the request is admitted and locked. */
class RestoredPersonErasuresTest extends BaseUnitTest {

    private static final long ACCOUNT = 47L;

    private final PersonDataService service = mock(PersonDataService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AccountDeletion accounts = mock(AccountDeletion.class);
    private final RestoredPersonErasures restored = new RestoredPersonErasures(
            service,
            jdbc,
            accounts,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(RestoredPeople.class));

    @Test
    void shouldMarkTheAccountThroughAccountsAfterTheRestoredRequestIsLocked() {
        var request = new PersonDataRequest();
        exists(true);
        when(service.admitAccountErasure(ACCOUNT)).thenReturn(request);

        assertThat(restored.admitAccount(ACCOUNT)).isEqualTo(request.getId());

        var order = inOrder(service, accounts);
        order.verify(service).admitAccountErasure(ACCOUNT);
        order.verify(service).resumeInRecovery(eq(request.getId()), anySet());
        order.verify(accounts).startErasureOnce(ACCOUNT);
        order.verifyNoMoreInteractions();
    }

    @Test
    void shouldLeaveTheAccountWhenTheRestoredDatabaseLacksItOrItsErasureFinished() {
        exists(false);
        assertThat(restored.admitAccount(ACCOUNT)).isNull();

        exists(true);
        when(service.admitAccountErasure(ACCOUNT)).thenReturn(null);
        assertThat(restored.admitAccount(ACCOUNT)).isNull();

        verifyNoInteractions(accounts);
    }

    private void exists(boolean exists) {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(ACCOUNT))).thenReturn(exists);
    }
}
