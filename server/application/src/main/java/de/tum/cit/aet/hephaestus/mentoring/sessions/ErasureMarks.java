package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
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
        copies.mark(event.workspaceId(), event.since(), event.looked());
    }

    @EventListener
    void mark(ChecksErased event) {
        copies.mark(event.workspaceId(), event.since(), SessionEnds.names(event.items()));
    }

    @EventListener
    void mark(ItemsErased event) {
        copies.mark(event.workspaceId(), event.since(), SessionEnds.names(event.items()));
    }
}
