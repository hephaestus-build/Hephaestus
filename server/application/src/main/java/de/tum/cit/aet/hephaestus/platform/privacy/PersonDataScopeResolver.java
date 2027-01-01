package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope.StoredOwnerOperation;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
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
public class PersonDataScopeResolver {
    private final PersonIdentityResolver identities;
    private final PersonDataRegistry modules;
    private final OwnerScope owners;

    public PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> subjects) {
        PersonScope person = identities.resolve(accountId, subjects);
        bind(person);
        return modules.withSources(Owner.REVIEWS, person);
    }

    /** The last batch can have left only part of the selection bound. */
    PersonScope forErasure(PersonScope person) {
        bind(person);
        return person;
    }

    void bind(PersonScope person) {
        owners.ofPerson(person.accountId(), person.identities());
    }
}
