package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CaseRepositoryAccess {
    private final RepositoryReadAccess repositories;

    // The case transaction belongs to a person. A private repository's reader list belongs to the workspace.
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean confirms(long workspaceId, long accountId, Set<Long> sources) {
        return !sources.isEmpty()
                && repositories
                        .confirmedForAll(workspaceId, sources, () -> List.of(accountId))
                        .containsAll(sources);
    }
}
