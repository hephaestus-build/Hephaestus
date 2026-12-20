package de.tum.cit.aet.hephaestus.operations.evaluation;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import java.util.Objects;
import java.util.UUID;

final class EvaluationFixtures {

    private EvaluationFixtures() {}

    static long developer(
            AccountRepository accounts, IdentityRepository identities, IdentityProviderRepository providers) {
        Account account = accounts.save(new Account("Evaluation fixture"));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        identity.setProviderUserKey(UUID.randomUUID().toString());
        identities.save(identity);
        return Objects.requireNonNull(account.getId());
    }
}
