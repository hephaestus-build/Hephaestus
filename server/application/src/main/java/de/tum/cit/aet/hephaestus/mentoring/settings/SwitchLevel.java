package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** The levels at which an admin turns conversations on or off. Each must be on, and the first that is off is named. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum SwitchLevel {
    ORGANIZATION(ActionStopReason.OFF_FOR_ORGANIZATION, Unanswered.OFF_FOR_ORGANIZATION),
    WORKSPACE(ActionStopReason.OFF_FOR_WORKSPACE, Unanswered.OFF_FOR_WORKSPACE),
    CONNECTION(ActionStopReason.OFF_FOR_CONNECTION, Unanswered.OFF_FOR_CONNECTION);

    /** Why a message did not leave. */
    private final ActionStopReason stopReason;

    /** Why a message of a person gets no answer. */
    private final Unanswered unanswered;
}
