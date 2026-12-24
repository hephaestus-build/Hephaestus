package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Listener for organization membership change events.
 * <p>
 * work.scm defines this interface and calls it when organization membership changes.
 * The consuming module implements this to sync scope members accordingly.
 * <p>
 * This follows the Dependency Inversion Principle: work.scm depends on the abstraction
 * it defines, not on consuming module concepts.
 */
public interface OrganizationMembershipListener {
    /**
     * Called when a member is added to an organization.
     *
     * @param event the membership added event data
     */
    void onMemberAdded(MembershipChangedEvent event);

    /**
     * Called when a member is removed from an organization.
     *
     * @param event the membership removed event data
     */
    void onMemberRemoved(MembershipChangedEvent event);

    /**
     * Called when organization membership data has been fully synced via scheduled sync.
     * <p>
     * Implementations should reconcile scope members with the synced organization data.
     * This is different from add/remove events which handle incremental webhook changes.
     *
     * @param event the organization sync completed event data
     */
    default void onOrganizationMembershipsSynced(OrganizationSyncedEvent event) {}

    /**
     * Event data for organization sync completion.
     *
     * @param organizationId    the organization's internal database ID
     * @param organizationLogin the organization login (GitHub login or GitLab group path)
     * @param rosterComplete    whether the provider listed the whole roster, so that an empty roster is a real
     *                          answer rather than a shortfall
     * @param listedUserIds     the people whom an incomplete list named. The stored roster also has people whom it
     *                          omits, and nothing tells whether those are still members
     */
    record OrganizationSyncedEvent(
            Long organizationId, String organizationLogin, boolean rosterComplete, Set<Long> listedUserIds) {

        /** The provider listed everybody, so the stored roster is what it listed. */
        public static OrganizationSyncedEvent complete(Long organizationId, String organizationLogin) {
            return new OrganizationSyncedEvent(organizationId, organizationLogin, true, Set.of());
        }
    }

    /**
     * Event data for organization membership changes.
     *
     * @param organizationId    the organization's internal database ID
     * @param organizationLogin the organization login (GitHub login or GitLab group path)
     * @param userId            the user's internal database ID
     * @param userLogin         the user login
     * @param role              the membership role (e.g., "admin", "member"), null for removals
     */
    record MembershipChangedEvent(
            Long organizationId,
            String organizationLogin,
            Long userId,
            String userLogin,
            @Nullable String role) {}
}
