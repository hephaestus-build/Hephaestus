package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

/** What a GitHub App installation without a workspace waits for. */
public enum GitHubInstallationWait {
    /** An instance admin must adopt it. */
    APPROVAL,
    /**
     * It gets its workspace without an approval, after nobody connects a workspace to GitHub any more. If an admin
     * disconnected GitHub from the workspace of the account, a person must connect it there again.
     */
    CONNECTION,
    /** The workspace of its organization is being deleted. Until that ends, an instance admin cannot adopt it. */
    DELETION,
}
