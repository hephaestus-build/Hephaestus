package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Who decides on which kinds of model work may run. No AI stops each of them. */
public enum AiModelScope {
    /** The workspace decides. A person's choice is no ceiling, and a missing choice stops nothing. */
    WORKSPACE,
    /**
     * A review about the person in a team workspace. The workspace decides, but In-house allows only an In-house model.
     * A missing choice stops nothing.
     */
    TEAM_REVIEW,
    /** The person's choice is the ceiling, and a missing choice allows no model. */
    PERSON;

    /** The kinds of model that may do work for a person with this choice. Empty when none may. */
    public Set<DataHandlingTier> models(@Nullable AiChoice choice) {
        return switch (this) {
            case WORKSPACE -> choice == AiChoice.NO_AI ? Set.of() : modelsForNobody();
            case TEAM_REVIEW ->
                choice == AiChoice.IN_HOUSE_ONLY ? Set.of(DataHandlingTier.IN_HOUSE) : WORKSPACE.models(choice);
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
            case WORKSPACE, TEAM_REVIEW -> Set.of(DataHandlingTier.values());
            // With nobody to choose, as loose as a choice can be.
            case PERSON -> models(AiChoice.CLOUD);
        };
    }
}
