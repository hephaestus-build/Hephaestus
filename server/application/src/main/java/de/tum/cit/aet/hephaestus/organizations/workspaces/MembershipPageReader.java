package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipPageQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class MembershipPageReader implements MembershipPageQuery {
    private final MembershipRepository memberships;

    @Override
    @Transactional(readOnly = true)
    public List<Long> accountIdsToRedact(long workspaceId) {
        return memberships.findAccountIdsToRedact(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCurrentMember(long workspaceId, long accountId) {
        return memberships.existsByWorkspace_IdAndId_AccountIdAndLeftAtIsNull(workspaceId, accountId);
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public List<Long> accountIdsEverJoined(long workspaceId) {
        return memberships.findAccountIdsEverJoined(workspaceId);
    }
}
