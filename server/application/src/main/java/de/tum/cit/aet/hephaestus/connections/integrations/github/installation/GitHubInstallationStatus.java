package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

/** Where a GitHub App installation stands. */
public enum GitHubInstallationStatus {
    /**
     * It has no workspace. It waits for a person, who is an instance admin or an admin of its disconnected workspace, or
     * for the deletion of the organization's workspace to free the organization.
     */
    PENDING,
    DECLINED,
    /** It got a workspace. If an instance admin decided that, the row has the time of the decision. */
    ADOPTED,
}
