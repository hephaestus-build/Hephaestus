package de.tum.cit.aet.hephaestus.project;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A team project on the audit trail. It names no member: an account's erasure rewrites no subject of this kind. The
 * count tells one membership change from the state before it. A join link change records the link's creation time and
 * its expiry if it has one, never the link itself, so a new link differs from none. Every other row leaves the times
 * out.
 */
record TeamProjectAuditSnapshot(
        String name,
        int memberCount,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Instant joinLinkCreatedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Instant joinLinkExpiresAt)
        implements ConfigAuditSnapshot {

    TeamProjectAuditSnapshot(String name, int memberCount) {
        this(name, memberCount, null, null);
    }
}
