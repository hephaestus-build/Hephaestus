package de.tum.cit.aet.hephaestus.work.activity.spi;

import java.util.List;

/** Repairs reconstructible activity after provider data has committed. */
public interface ActivityLedgerRepair {
    int reconcileRepository(long workspaceId, long repositoryId);

    /** Corrects existing commit activity from one provider answer, including an explicit clear. */
    int correctCommitActors(long resolutionId);

    /** Clears the actor of the activity of each given commit whose author an erasure removed. */
    int clearErasedCommitActors(List<Long> commitIds);
}
