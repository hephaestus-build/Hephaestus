package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Keeps derived activity in the same transaction as the correction or the erasure of a commit's author. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CommitIdentityCorrectionListener {
    private final ActivityLedgerRepair repair;

    @EventListener
    public void onCommitIdentityCorrected(ScmDomainEvent.CommitIdentityCorrected event) {
        repair.correctCommitActors(event.resolutionId());
    }

    /** The author's link can have named another person, whose activity then holds work that was never theirs. */
    @EventListener
    public void onCommitAuthorsErased(ScmDomainEvent.CommitAuthorsErased event) {
        repair.clearErasedCommitActors(event.commitIds());
    }
}
