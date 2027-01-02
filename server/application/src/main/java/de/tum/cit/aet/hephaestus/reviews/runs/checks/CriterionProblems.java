package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionNotMet;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Tells who listens that a review found a problem in the work of a person. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CriterionProblems {
    private final CriterionAnswersRepository rows;
    private final ApplicationEventPublisher events;

    /** In the transaction that stores the answers, so that a result that is rolled back announces nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void announce(long workspace, UUID review, Instant recordedAt) {
        rows.found(workspace, review, recordedAt)
                .forEach(found -> events.publishEvent(
                        new CriterionNotMet(workspace, found.account(), found.criterion(), found.check())));
    }
}
