package de.tum.cit.aet.hephaestus.accounts.account;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountPreferencesQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AccountPreferencesQueryAdapter implements AccountPreferencesQuery {
    private final People accounts;
    private final ResearchParticipationQuery research;

    @Override
    @Transactional(readOnly = true)
    public Optional<PreferencesView> preferencesForAccount(Long accountId) {
        return accounts.find(accountId)
                .map(account ->
                        new PreferencesView(research.participates(accountId), account.feedbackDeliveryEnabled()));
    }
}
