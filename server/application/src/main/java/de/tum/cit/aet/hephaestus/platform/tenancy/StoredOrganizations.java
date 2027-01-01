package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.util.List;
import java.util.Optional;

/** What Accounts stores about each organization, for work that has none yet. It answers in every runtime role. */
public interface StoredOrganizations {
    Optional<OrganizationContext> active(long organizationId);

    List<OrganizationContext> active();

    OrganizationContext require(long organizationId);

    List<OrganizationContext> all();
}
