package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope.StoredOwnerOperation;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Resolves the subject's identities and derived evidence in the transaction that reads the person's stores. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@StoredOwnerOperation
class PersonDataScopeResolver {
    private final PersonIdentityResolver identities;
    private final PersonDataRegistry modules;
    private final OwnerScope owners;

    PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> subjects) {
        PersonScope person = identities.resolve(accountId, subjects);
        bind(person);
        return modules.withSources(Owner.REVIEWS, person);
    }

    /**
     * What an erasure of {@code person} selects and erases: also the rows at the other addresses of the person's team.
     * The request keeps the scope of {@link #resolve}, so a delivery of the same preview never shows those rows.
     */
    PersonScope forErasure(PersonScope person) {
        PersonScope everywhere = identities.atEveryAddress(person);
        // Resolving in groups leaves the last group bound, and the other addresses belong to the person too.
        bind(everywhere);
        return everywhere.equals(person) ? person : modules.withSources(Owner.REVIEWS, everywhere);
    }

    void bind(PersonScope person) {
        owners.ofPerson(person.accountId(), person.identities());
    }
}
