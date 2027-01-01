package de.tum.cit.aet.hephaestus.context.entities.items.scm.activity;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.spi.ActivityScmFacts;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ActivityScmFactsAdapter implements ActivityScmFacts {
    private final UserRepository users;

    @Override
    public Optional<User> user(long userId) {
        return users.findById(userId);
    }

    @Override
    public List<User> users(Collection<Long> userIds) {
        return users.findAllById(userIds);
    }

    @Override
    public User userReference(long userId) {
        return users.getReferenceById(userId);
    }
}
