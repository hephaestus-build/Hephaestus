package de.tum.cit.aet.hephaestus.integration.scm.domain.user;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Whether a GitHub or GitLab user is an erased person (#6185). A sync writes neither the person's mirror profile nor
 * their organization, team or repository membership. The database triggers apply the same check to every write, so
 * this one only lets a writer skip early, before a login conflict or an entity save.
 */
@Component
@RequiredArgsConstructor
public class ErasedScmPeople {
    private final PersonProcessingSuppression suppression;

    /** An SCM person's subject is the decimal native ID, with no team. */
    public boolean erased(long providerId, long nativeId) {
        return suppression.isSuppressed(providerId, Long.toString(nativeId), null);
    }

    public boolean erased(User user) {
        Long providerId = user.getProvider().getId();
        return providerId != null && erased(providerId, user.getNativeId());
    }
}
