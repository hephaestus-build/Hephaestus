package de.tum.cit.aet.hephaestus.reviews.history.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import java.util.ArrayList;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class ReviewsAdapter implements Reviews {
    private final UsageRepository usage;
    private final ActorPlaces places;

    /** A person of several workspaces counts once, so only this method sees who they are. Only the totals leave it. */
    @Override
    @Transactional(readOnly = true)
    public Usage usage() {
        var people = new HashSet<Long>();
        var work = new ArrayList<Long>();
        places.inOwnWorkspaces(workspace -> {
            people.addAll(usage.people(workspace));
            long reviewed = usage.work(workspace);
            if (reviewed > 0) work.add(reviewed);
        });
        return new Usage(
                work.size(),
                people.size(),
                work.stream().mapToLong(Long::longValue).sum());
    }
}
