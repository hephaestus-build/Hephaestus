/**
 * GitHub lifecycle entry points. {@code GitHubProvisioningAdapter} calls
 * {@code GitHubInstallationProvisioning} to create or shape an installation's workspace, and
 * {@code GitHubInstallationLifecycle} for later account and repository-selection changes. Connections binds the
 * installation to the workspace, and publishes its end and its suspension, which the workspace follows.
 * The rest of the closed {@code work.scm.github} module stays unreachable from outside.
 */
@org.springframework.modulith.NamedInterface("github-lifecycle")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;
