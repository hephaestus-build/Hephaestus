package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

// A mark for a bot must not create an account.
@Service
@RequiredArgsConstructor
public class ActivityPersonWriteAdmission {
    private final ActivityScmFacts scm;
    private final Removals removals;

    public boolean hold(User actor) {
        return removals.holdForWrite(List.of(identity(actor)));
    }

    public boolean holdActor(long actorId) {
        return scm.user(actorId).map(this::hold).orElse(false);
    }

    private static PersonIdentity identity(User actor) {
        return new PersonIdentity(actor.getProviderId(), actor.getNativeId().toString(), null);
    }
}
