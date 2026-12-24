package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.List;

/**
 * The erased people of one provider server, for a sweep that leaves the people of other tests alone. The application's
 * own sweep still runs whenever any test writes a person, so it can repair a row first: assert the rows, not the count.
 */
record ErasedPeopleOf(long providerId, ErasureRequestRows requests) implements ErasureRequestRows {
    @Override
    public List<PersonIdentity> erasedWithoutTeam() {
        return requests.erasedWithoutTeam().stream()
                .filter(erased -> erased.providerId() == providerId)
                .toList();
    }

    @Override
    public Held held(PersonIdentity identity) {
        return requests.held(identity);
    }
}
