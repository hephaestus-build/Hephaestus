package de.tum.cit.aet.hephaestus.platform.audit.spi;

import org.jspecify.annotations.Nullable;

/**
 * Workspaces implements this check. Both audit ledgers ask it when they write an entry, so a producer
 * can neither forget the flag nor claim one it did not earn.
 */
public interface ElevatedAccess {
    /** The grant that admitted this request to this workspace, if any. */
    @Nullable
    Long grantId(long workspaceId);
}
