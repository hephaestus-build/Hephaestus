package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.util.List;
import java.util.Optional;

/** The organization directory for background jobs. It answers in every runtime role. */
public interface StoredOrganizations {
    Optional<OrganizationContext> active(long organizationId);

    /** The active organization at a host name of an address, in any letter case. */
    Optional<OrganizationContext> active(String host);

    List<OrganizationContext> active();

    OrganizationContext require(long organizationId);

    List<OrganizationContext> all();

    List<Long> workspaces(long organizationId);
}
