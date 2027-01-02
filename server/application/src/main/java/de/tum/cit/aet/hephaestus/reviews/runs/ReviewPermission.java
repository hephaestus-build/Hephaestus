package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.OrganizationReviews;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether the organization has Reviews on. The switch of a workspace comes after it. Each read asks the database,
 * because a cache would let a Review start just after the switch went off.
 */
@Service
@Order(2) // Its reason comes after those of Mentoring.
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
@Transactional(readOnly = true)
public class ReviewPermission implements SendPermission, OrganizationReviews {
    private final ReviewSwitchRepository switches;

    @Override
    public boolean enabled() {
        return switches.read().enabled();
    }

    /** The same, and the switch does not change until the running transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold() {
        switches.hold();
        return switches.read().enabled();
    }

    /** When Reviews were last turned off, also after they are on again. A Review that started before this time ends. */
    public Optional<Instant> lastOff() {
        return switches.lastOff();
    }

    /** Only a message with a Finding obeys this switch. */
    @Override
    public Answer ask(Message message) {
        if (!message.findings()) return Answer.FREE;
        var read = switches.read();
        return new Answer(read.enabled() ? null : Off.REVIEWS, read.timesOff());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer hold(Message message) {
        if (message.findings()) switches.hold();
        return ask(message);
    }
}
