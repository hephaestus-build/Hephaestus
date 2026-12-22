package de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption;

/** Which of GitHub's reports on an installation count for a workspace. */
public interface GitHubInstallationReports {
    /**
     * Whether GitHub's reports on the installation change the workspace. An admin's suspension keeps the installation
     * with the workspace. A disconnect, or another active source control connection, ends that.
     */
    boolean appliesTo(long workspaceId, long installationId);
}
