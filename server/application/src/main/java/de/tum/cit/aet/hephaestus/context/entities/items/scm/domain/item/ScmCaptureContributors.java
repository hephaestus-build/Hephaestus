package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A change requires a complete commit range and consent from all its contributors. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCaptureContributors {
    private final ProviderUserRepository users;
    private final ScmCaptureConsent consent;
    private final ScmRangeAuthors rangeAuthors;

    Function<ProviderUser, ScmCaptureConsent.Contributor> contributorsFor(Collection<ProviderUser> people) {
        return consent.contributorsFor(people);
    }

    @Transactional(readOnly = true)
    public Optional<Set<PersonIdentity>> changeAuthors(PreparedReview range) {
        var people = rangeAuthors.of(range);
        if (!people.complete()) return Optional.empty();
        var rows = users.findAllById(List.copyOf(people.userIds()));
        if (rows.size() != people.userIds().size()) return Optional.empty();
        var contributor = consent.contributorsFor(rows);
        var authors = new HashSet<PersonIdentity>();
        for (var user : rows) {
            var person = contributor.apply(user);
            if (!consent.permitsChange(person)) return Optional.empty();
            authors.add(person.identity());
        }
        return Optional.of(Set.copyOf(authors));
    }

    /** Whether AI may read this person's words. See {@link ScmCaptureConsent#mayRead}. */
    boolean mayRead(ScmCaptureConsent.Contributor contributor) {
        return consent.mayRead(contributor);
    }
}
