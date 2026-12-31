package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsErased;
import de.tum.cit.aet.hephaestus.work.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.work.evidence.PersonWorkErased;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * An export of now must not hold what an erasure ends. So the sessions get their marks and the ready exports end while
 * the erasure still runs. {@link ToolDisconnects} tells the sessions after the commit.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasureMarks {
    private final CopyEnds copies;

    @EventListener
    void mark(PersonWorkErased event) {
        copies.mark(event.workspaceId(), event.since(), null);
    }

    @EventListener
    void mark(ResultsErased event) {
        copies.mark(event.workspaceId(), event.since(), event.items());
    }

    @EventListener
    void mark(ItemsErased event) {
        copies.mark(event.workspaceId(), event.since(), event.items());
    }
}
