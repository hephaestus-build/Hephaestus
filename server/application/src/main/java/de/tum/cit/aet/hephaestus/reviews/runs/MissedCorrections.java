package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * Asks once more about work that changed while a person corrected an answer about it. The run did not know the
 * correction, and the correction did not know the change. The next run gets both. The event outlives a restart.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MissedCorrections {
    private static final Logger log = LoggerFactory.getLogger(MissedCorrections.class);

    private final AnotherLook looks;

    /** @param root the first cause of the review whose run missed the correction */
    record Missed(long workspaceId, long itemId, UUID reviewId, String root) {}

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(Missed event) {
        var answer = looks.request(
                new AnotherLook.Look(
                        event.workspaceId(),
                        event.itemId(),
                        "review:" + event.reviewId(),
                        "correction",
                        null,
                        "A person corrected an earlier answer while the last review ran. Answer again with the correction.",
                        event.root()),
                () -> true);
        if (answer instanceof AnotherLook.Answer.Refused)
            log.info("No second look after a correction: reviewId={}", event.reviewId());
    }
}
