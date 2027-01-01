package de.tum.cit.aet.hephaestus.accounts.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AccountPreferencesServiceTest extends BaseUnitTest {

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final Account account = new Account("Octocat");
    private final AccountDirectoryService directory = new AccountDirectoryService(
            accounts, mock(IssuedJwtRepository.class), Clock.systemUTC(), event -> {}, (kind, refs) -> {});
    private final AccountPreferencesService service = new AccountPreferencesService(directory, directory);

    AccountPreferencesServiceTest() {
        account.setId(42L);
        account.setTimeZone("Europe/Berlin");
        when(accounts.findByIdForUpdate(42L)).thenReturn(Optional.of(account));
        when(accounts.findById(42L)).thenReturn(Optional.of(account));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldChangeAccountDeliveryChoiceWhenSettingsAreSaved(boolean enabled) {
        var result = service.updateUserSettings(42L, new UpdateUserSettingsDTO(enabled, "Asia/Tokyo"));
        assertThat(result.practiceFeedbackDeliveryEnabled()).isEqualTo(enabled);
        assertThat(account.isFeedbackDeliveryEnabled()).isEqualTo(enabled);
        assertThat(result.timeZone()).isEqualTo("Asia/Tokyo");
        assertThat(account.getTimeZone()).isEqualTo("Asia/Tokyo");
    }
}
