package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.io.Serial;
import org.jspecify.annotations.Nullable;

/** A model was newly chosen for personal conversations that could not answer one, or not in that tier. */
public class PersonalModelUnusableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final @Nullable PersonalModelProblem reason;
    private final @Nullable DataHandlingTier declaredTier;

    private PersonalModelUnusableException(
            String message, @Nullable PersonalModelProblem reason, @Nullable DataHandlingTier declaredTier) {
        super(message);
        this.reason = reason;
        this.declaredTier = declaredTier;
    }

    static PersonalModelUnusableException because(PersonalModelProblem reason) {
        return new PersonalModelUnusableException(
                switch (reason) {
                    case DISABLED -> "This model or its connection is turned off. Turn it on first.";
                    case PRICE_INCOMPLETE ->
                        "This model has no complete price. Enter all four rates, or select No metered API cost, first.";
                    case LIMITS_UNKNOWN ->
                        "This model has no context window or output limit. Enter both on the model first.";
                },
                reason,
                null);
    }

    static PersonalModelUnusableException declaredAs(DataHandlingTier tier) {
        return new PersonalModelUnusableException(
                switch (tier) {
                    case IN_HOUSE -> "This is an in-house model. Select it as the in-house model instead.";
                    case CLOUD -> "This is a cloud model. Select it as the cloud model instead.";
                    case UNDECLARED -> "Nobody has declared who runs this model. Declare its data handling first.";
                },
                null,
                tier);
    }

    static PersonalModelUnusableException gone() {
        return new PersonalModelUnusableException("This model no longer exists. Select another one.", null, null);
    }

    /** Why the model cannot answer; {@code null} when it was chosen for another tier, or is gone. */
    public @Nullable PersonalModelProblem reason() {
        return reason;
    }

    /** The tier that the model has instead of the one it was chosen for. */
    public @Nullable DataHandlingTier declaredTier() {
        return declaredTier;
    }
}
