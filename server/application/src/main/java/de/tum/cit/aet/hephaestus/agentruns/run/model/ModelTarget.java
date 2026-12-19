package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import org.jspecify.annotations.Nullable;

/**
 * The model a call goes to: whose connection, which connection and which model, in which workspace. Equal targets are
 * the same model, so a target is a map key and a comparison. A field is null when the route does not know it.
 *
 * @param scope who pays for the call through this connection
 */
public record ModelTarget(
        @Nullable UsageFundingSource scope,
        @Nullable Long connectionId,
        @Nullable Long modelId,
        @Nullable Long workspaceId) {
    /** The target of a route that names no model. */
    public static final ModelTarget NONE = new ModelTarget(null, null, null, null);
}
