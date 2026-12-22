package de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption;

/** Where a GitHub App installation stands. */
public enum GitHubInstallationRequestStatus {
    /** It has no workspace and waits for a person: an instance admin, or an admin of its disconnected workspace. */
    PENDING,
    DECLINED,
    /** It got a workspace. If an instance admin decided that, the row has the time of the decision. */
    ADOPTED,
}
