/**
 * Instance-wide operator settings: one row shared by every workspace, holding the emergency
 * silent-mode brake and the public address that the database belongs to. Maintenance and incident controls, not the
 * per-workspace rollout flow.
 *
 * <p>Other modules read the operator statement and activity policy through {@code workspaces.instance}.
 * Writes to other systems ask for the brake through {@code SilentModeQuery}, which this package answers.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.operations.settings;
