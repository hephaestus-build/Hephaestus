package de.tum.cit.aet.hephaestus.project;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A team project on the audit trail. It names no member: an account's erasure rewrites no subject of this kind. The
 * count tells one membership change from the state before it. The join link's creation time tells a new link from
 * none, and never holds the link itself; it is left out while the team has no link.
 */
record TeamProjectAuditSnapshot(
        String name,
        int memberCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Instant joinLinkCreatedAt)
        implements ConfigAuditSnapshot {

    TeamProjectAuditSnapshot(String name, int memberCount) {
        this(name, memberCount, null);
    }
}
