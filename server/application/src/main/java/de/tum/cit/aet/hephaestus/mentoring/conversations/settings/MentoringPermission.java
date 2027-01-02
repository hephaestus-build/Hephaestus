package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.FeedbackSending;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether the switches of Mentoring allow a conversation. Each read asks the database, because a cache would let a
 * message leave just after a switch went off. It fails when the workspace is gone: nothing may then leave.
 */
@Service
@Order(1) // Its reasons come before the one of Reviews.
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MentoringPermission implements SendPermission, FeedbackSending {
    private final MentoringSwitchRepository switches;

    /**
     * The first level that is off for these conversations, or empty when Hephaestus may take part.
     *
     * @param connectionId null for a conversation in the app
     */
    public Optional<SwitchLevel> off(long workspaceId, @Nullable Long connectionId, Conversations which) {
        return read(workspaceId, connectionId).off(which);
    }

    @Override
    public Answer ask(Message message) {
        var which = message.direct() ? Conversations.PRIVATE : Conversations.SHARED;
        var read = read(message.workspaceId(), message.connectionId());
        // A connection that the workspace does not have allows nothing.
        var off = read.connection(which) == null ? Optional.of(SwitchLevel.CONNECTION) : read.off(which);
        return new Answer(off.map(SwitchLevel::off).orElse(null), read.timesOff(which));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer hold(Message message) {
        switches.hold();
        return ask(message);
    }

    @Override
    public State of(long workspaceId) {
        var read = read(workspaceId, null);
        var off = read.off(Conversations.SHARED);
        return new State(
                off.isEmpty(),
                off.filter(SwitchLevel.ORGANIZATION::equals).isPresent(),
                read.timesOff(Conversations.SHARED));
    }

    private MentoringSwitches read(long workspaceId, @Nullable Long connectionId) {
        return switches.read(workspaceId, connectionId)
                .orElseThrow(() -> new IllegalStateException("The workspace of the switches is gone"));
    }
}
