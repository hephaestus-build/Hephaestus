package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission.Off;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** The levels at which an admin turns conversations on or off. Each must be on, and the first that is off is named. */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum SwitchLevel {
    ORGANIZATION(Off.ORGANIZATION, Unanswered.OFF_FOR_ORGANIZATION),
    WORKSPACE(Off.WORKSPACE, Unanswered.OFF_FOR_WORKSPACE),
    CONNECTION(Off.CONNECTION, Unanswered.OFF_FOR_CONNECTION);

    /** The same level for a message that leaves. */
    private final Off off;

    /** Why a message of a person gets no answer. */
    private final Unanswered unanswered;
}
