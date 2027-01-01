package de.tum.cit.aet.hephaestus.accounts.account;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@WorkspaceAgnostic("Feedback choices apply to every workspace of one account")
@RequiredArgsConstructor
public class AccountPreferencesService {
    private final AccountDirectory accounts;
    private final People people;

    @Transactional(readOnly = true)
    public UserSettingsDTO getUserSettings(long accountId) {
        return settings(accountId);
    }

    @Transactional
    public UserSettingsDTO updateUserSettings(long accountId, UpdateUserSettingsDTO settings) {
        accounts.setFeedbackDeliveryEnabled(accountId, settings.practiceFeedbackDeliveryEnabled());
        if (settings.timeZone() != null) {
            accounts.setTimeZone(accountId, settings.timeZone());
        }
        return settings(accountId);
    }

    private UserSettingsDTO settings(long accountId) {
        return new UserSettingsDTO(
                people.find(accountId).orElseThrow().feedbackDeliveryEnabled(),
                people.timeZone(accountId).map(ZoneId::getId).orElse(null));
    }
}
