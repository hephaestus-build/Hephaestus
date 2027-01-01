package de.tum.cit.aet.hephaestus.accounts.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class AccountStandingTest extends BaseUnitTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"ACTIVE", "UNCLAIMED", "BLOCKED", "DELETING", "DELETED"})
    void settingsWaitForTheActingAccountBeforeCheckingItsStanding(@Nullable String status) {
        var accounts = mock(AccountRepository.class);
        when(accounts.lockStatusForShare(42L)).thenReturn(Optional.ofNullable(status));
        var directory = new AccountDirectoryService(
                accounts, mock(IssuedJwtRepository.class), Clock.systemUTC(), event -> {}, (kind, refs) -> {});

        assertThat(directory.holdActiveAccount(42L)).isEqualTo("ACTIVE".equals(status));
        verify(accounts).lockStatusForShare(42L);
    }
}
