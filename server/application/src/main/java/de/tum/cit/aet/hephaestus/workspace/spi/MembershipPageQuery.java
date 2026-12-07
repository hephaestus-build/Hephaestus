package de.tum.cit.aet.hephaestus.workspace.spi;

import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface MembershipPageQuery {
    Page<Long> viewableAccountIds(long workspaceId, Pageable pageable);

    /**
     * Every current member whose account erasure runs or failed, unpaged. Redaction must still remove their names, and
     * no bounded page of other members may push them out.
     */
    List<Long> erasingAccountIds(long workspaceId);

    boolean isCurrentMember(long workspaceId, long accountId);
}
