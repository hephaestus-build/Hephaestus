package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Cross-module port: the instance's default for the shared-model budget of a new workspace. AI models owns the setting;
 * the workspace factory copies it into each workspace it creates.
 */
@FunctionalInterface
public interface NewWorkspaceBudgets {
    NewWorkspaceBudget sharedModelBudget();
}
