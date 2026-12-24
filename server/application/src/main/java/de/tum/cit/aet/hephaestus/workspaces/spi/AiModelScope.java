package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Who decides on which kinds of model work may run. No AI stops both. */
public enum AiModelScope {
    /** The workspace decides. A person's choice is no ceiling, and a missing choice stops nothing. */
    WORKSPACE,
    /** The person's choice is the ceiling, and a missing choice allows no model. */
    PERSON;

    /** The kinds of model that may do work for a person with this choice. Empty when none may. */
    public Set<DataHandlingTier> models(@Nullable AiChoice choice) {
        return switch (this) {
            case WORKSPACE -> choice == AiChoice.NO_AI ? Set.of() : modelsForNobody();
            case PERSON ->
                switch (choice) {
                    case null -> Set.of();
                    case NO_AI -> Set.of();
                    case IN_HOUSE_ONLY -> Set.of(DataHandlingTier.IN_HOUSE);
                    case CLOUD -> Set.of(DataHandlingTier.IN_HOUSE, DataHandlingTier.CLOUD);
                };
        };
    }

    /** The kinds of model that may do work that concerns nobody. */
    public Set<DataHandlingTier> modelsForNobody() {
        return switch (this) {
            case WORKSPACE -> Set.of(DataHandlingTier.values());
            // With nobody to choose, as loose as a choice can be.
            case PERSON -> models(AiChoice.CLOUD);
        };
    }
}
