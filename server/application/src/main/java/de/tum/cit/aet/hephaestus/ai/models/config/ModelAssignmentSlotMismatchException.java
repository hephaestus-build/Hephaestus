package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.io.Serial;
import org.jspecify.annotations.Nullable;

/**
 * A model cannot fill the tier row it was assigned to. The client names tiers from its own label
 * registry, so the response carries {@link #declaredTier()} and the detail stays label-free; an
 * undeclared model is not declared as any tier and carries none.
 */
public class ModelAssignmentSlotMismatchException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final @Nullable DataHandlingTier declaredTier;

    private ModelAssignmentSlotMismatchException(String message, @Nullable DataHandlingTier declaredTier) {
        super(message);
        this.declaredTier = declaredTier;
    }

    public static ModelAssignmentSlotMismatchException declaredAs(DataHandlingTier declaredTier) {
        return new ModelAssignmentSlotMismatchException(
                "This model is declared as a different tier. Assign it to that row.", declaredTier);
    }

    public static ModelAssignmentSlotMismatchException undeclared() {
        return new ModelAssignmentSlotMismatchException(
                "This model’s data handling is not declared yet. "
                        + "Declare it first, or assign it to Members who have not chosen.",
                null);
    }

    public @Nullable DataHandlingTier declaredTier() {
        return declaredTier;
    }
}
