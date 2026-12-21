package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.UUID;

/**
 * Deletes again, after a database restore, the questions outside a workspace that a person deleted and that the erasure
 * recovery manifest lists.
 */
public interface RestoredPersonalQuestionDeletions {

    /**
     * Deletes each listed question with its answer, and fences its request.
     *
     * @param requestIds the requests that the deleted questions opened
     * @return whether it changed anything: false when the restore has none of them or they are deleted already
     */
    boolean deleteAgain(long accountId, List<UUID> requestIds);
}
