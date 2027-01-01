package de.tum.cit.aet.hephaestus.context.entities.items.scm.activity;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.spi.ActivityScmFacts;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ActivityScmFactsAdapter implements ActivityScmFacts {
    private final ProviderUserRepository users;

    @Override
    public Optional<ProviderUser> user(long userId) {
        return users.findById(userId);
    }

    @Override
    public List<ProviderUser> users(Collection<Long> userIds) {
        return users.findAllById(userIds);
    }

    @Override
    public ProviderUser userReference(long userId) {
        return users.getReferenceById(userId);
    }
}
