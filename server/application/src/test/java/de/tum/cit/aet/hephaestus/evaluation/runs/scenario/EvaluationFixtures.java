package de.tum.cit.aet.hephaestus.evaluation.runs.scenario;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import java.util.Objects;
import java.util.UUID;

final class EvaluationFixtures {

    private EvaluationFixtures() {}

    static long developer(
            AccountRepository accounts, IdentityRepository identities, IdentityProviderRepository providers) {
        Account account = accounts.save(new Account("Evaluation fixture"));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        identity.setProviderUserKey(UUID.randomUUID().toString());
        identities.save(identity);
        return Objects.requireNonNull(account.getId());
    }
}
