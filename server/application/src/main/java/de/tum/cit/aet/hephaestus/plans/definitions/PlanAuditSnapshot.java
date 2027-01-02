package de.tum.cit.aet.hephaestus.plans.definitions;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/**
 * A Mentoring Plan on the audit trail. The trail outlives the name of a person. Thus, a snapshot says how many people a
 * plan names and whether it has a contact, never who.
 *
 * @param revision differs after each change, so a change of the draft or from one contact to another is on the trail too
 */
record PlanAuditSnapshot(
        @Nullable String name,
        long revision,
        PlanAudience audience,
        int namedPeople,
        boolean hasContact,
        @Nullable Integer publishedVersion)
        implements ConfigAuditSnapshot {}
