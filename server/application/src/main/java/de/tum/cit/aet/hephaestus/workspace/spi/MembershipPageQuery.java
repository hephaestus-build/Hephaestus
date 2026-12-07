package de.tum.cit.aet.hephaestus.workspace.spi;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface MembershipPageQuery {
    /** Redaction must still remove the names of members whose account erasure is running or has failed. */
    Page<Long> accountIdsForNameRedaction(long workspaceId, Pageable pageable);

    boolean isCurrentMember(long workspaceId, long accountId);
}
