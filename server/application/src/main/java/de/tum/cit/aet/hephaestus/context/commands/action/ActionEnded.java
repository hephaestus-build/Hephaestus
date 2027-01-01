package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An action that ended, as its adapter learns it in the transaction that ended it.
 *
 * @param wanted whether the action put something at the provider or removed it
 * @param readbackRef the provider's name for the effect, when it is {@link ActionState#DONE}
 * @param foundDuringRestore a restore check ended the action after proving its own provider effect
 *     ({@link CheckResult.Found#ownEffect})
 */
public record ActionEnded(
        UUID id,
        @Nullable Long workspaceId,
        ActionKind kind,
        String idempotencyKey,
        Wanted wanted,
        ActionState state,
        ActionStopReason reason,
        @Nullable String readbackRef,
        @Nullable String decisionCode,
        boolean foundDuringRestore) {}
