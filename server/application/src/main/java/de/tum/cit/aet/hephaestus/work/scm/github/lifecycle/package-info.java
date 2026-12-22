/**
 * GitHub lifecycle entry points. {@code GitHubWorkspaceProvisioningAdapter} calls
 * {@code GitHubInstallationProvisioning} to create or shape an installation's workspace, and
 * {@code GitHubInstallationLifecycle} for later installation and repository-selection changes. Connections binds the
 * installation to the workspace.
 * The rest of the closed {@code work.scm.github} module stays unreachable from outside.
 */
@org.springframework.modulith.NamedInterface("github-lifecycle")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;
