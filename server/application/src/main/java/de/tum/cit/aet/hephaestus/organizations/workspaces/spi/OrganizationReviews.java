package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

/** Whether the current organization permits reviews, before a workspace applies its own settings. */
public interface OrganizationReviews {
    boolean enabled();
}
