package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** The mirrored people of a provider: opaque native mirror ids, and the names that the provider shows for them. */
public interface ProviderPersonLookup {
    /** The rows of this person. An Outline identity without a team names them in each team. */
    List<Long> mirrorIds(PersonIdentity identity);

    /** The login to show for exactly this person. Empty if none is known, also while the row holds a stand-in for it. */
    Optional<String> shownLogin(PersonIdentity identity);

    /** The logins of these mirrored people, as stored. An id that this lookup does not own has none. */
    List<ProviderLogin> logins(Collection<Long> mirrorIds);

    /** The names of these mirrored people by which a text can name them: logins, display names, names on commits. */
    List<String> names(Collection<Long> mirrorIds);
}
