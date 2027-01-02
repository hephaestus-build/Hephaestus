package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The switches of each level. A lower level keeps its own value while a higher one is off.
 *
 * @param connectionShared null when no connection was asked for, or when the workspace does not have it
 * @param connectionPrivate null in the same case
 * @param sharedTimesOff how often a level was turned off for shared conversations, over all levels. A decision keeps the
 *     number, so turning a level on again releases nothing from before
 * @param privateTimesOff the same for private conversations
 */
record MentoringSwitches(
        boolean organization,
        boolean workspaceShared,
        boolean workspacePrivate,
        @Nullable Boolean connectionShared,
        @Nullable Boolean connectionPrivate,
        long sharedTimesOff,
        long privateTimesOff) {
    boolean workspace(Conversations which) {
        return which == Conversations.SHARED ? workspaceShared : workspacePrivate;
    }

    @Nullable
    Boolean connection(Conversations which) {
        return which == Conversations.SHARED ? connectionShared : connectionPrivate;
    }

    long timesOff(Conversations which) {
        return which == Conversations.SHARED ? sharedTimesOff : privateTimesOff;
    }

    /** The first level that is off, without the one of the connection. */
    Optional<SwitchLevel> offAboveConnection(Conversations which) {
        if (!organization) return Optional.of(SwitchLevel.ORGANIZATION);
        return workspace(which) ? Optional.empty() : Optional.of(SwitchLevel.WORKSPACE);
    }

    /** The first level that is off. */
    Optional<SwitchLevel> off(Conversations which) {
        var above = offAboveConnection(which);
        if (above.isPresent()) return above;
        return Boolean.FALSE.equals(connection(which)) ? Optional.of(SwitchLevel.CONNECTION) : Optional.empty();
    }
}
