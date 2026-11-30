package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.UUID;

/**
 * Ends again, after a database restore, what the erasure recovery manifest lists of submitted team work. Only a version
 * that is still available changes, so an erased or expired version keeps its state.
 */
public interface RestoredTeamWork {

    /**
     * Withdraws the version, which deletes its content.
     *
     * @return whether it withdrew: false when the restore holds no available version of that id in the workspace
     */
    boolean withdrawAgain(long workspaceId, UUID versionId);

    /**
     * Deletes the notes of every version that the account submitted in the workspace, as leaving it did. The versions
     * stay with their teams.
     *
     * @return how many notes it deleted
     */
    int deleteDepartedNotesAgain(long workspaceId, long accountId);
}
