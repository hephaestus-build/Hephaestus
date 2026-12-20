package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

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

    /**
     * Sets the default project end again and ends each available version no later than the keep-until it recorded, or
     * clears the default project end when both are null. The recorded keep-until counts, not one from today's keep
     * period. Team mentoring and the workspace state do not matter: the restore must hold what the live installation
     * held.
     */
    void changeDefaultProjectEndAgain(long workspaceId, @Nullable LocalDate endsOn, @Nullable Instant keepUntil);

    /**
     * Sets one team project's end again and ends each of that project's available versions no later than the keep-until
     * it recorded, or clears the project's end when both are null. A sibling project and the workspace's end stay as
     * they are. A team that the restore does not hold, or that is removed, gets no end. The recorded keep-until counts,
     * as for the workspace's end.
     */
    void changeTeamProjectEndAgain(
            long workspaceId, UUID teamId, @Nullable LocalDate endsOn, @Nullable Instant keepUntil);
}
