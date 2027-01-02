package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/**
 * A Program on the audit trail. The trail outlives the name of a person. Thus, a snapshot says how many people a
 * program names and whether it has a contact, never who.
 *
 * @param revision differs after each change, so a change of the draft or from one contact to another is on the trail too
 */
record ProgramAuditSnapshot(
        @Nullable String name,
        long revision,
        ProgramAudience audience,
        int namedPeople,
        boolean hasContact,
        @Nullable Integer publishedVersion)
        implements ConfigAuditSnapshot {}
