package de.tum.cit.aet.hephaestus.organizations.workspaces;

/**
 * Type of git provider account associated with a workspace.
 */
public enum AccountType {
    /**
     * Organization account (GitHub organization, GitLab group)
     */
    ORG,

    /**
     * User account (GitHub user). A GitLab workspace is always a group's, so it is never this.
     */
    USER,
}
