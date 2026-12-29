package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorPlaceRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorWorkspaceErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The mentor rows of a workspace belong to many accounts and boards, so no owner scope reaches them all: owner functions
 * erase them. A Slack disconnect or restore erases the Slack questions through the Slack content eraser, and a
 * workspace purge erases every row here. A disconnect also erases the Slack places with their answers, and a purge
 * every place of the workspace. A second call erases nothing.
 *
 * <p>The purge runs this after the Slack content eraser and before it deletes the reviews and the boards. It locks
 * every mentor row of the workspace in the order of every mentor eraser, as a person's erasure does, so the two wait
 * for each other instead of deadlocking (transactions.mdx § 6). The deletion of a review or a board then finds no mentor
 * request, event, attempt, effect or source. Only a board's ordering row ({@code mentor_board_owner}) goes with its
 * board: it names no person, and no person's erasure locks it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorWorkspaceCleanup implements MentorWorkspaceErasure, WorkspacePurgeContributor {
    private final MentorSourceRepository sources;
    private final MentorPlaceRepository places;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseSlackRows(long workspaceId) {
        sources.eraseSlack(workspaceId);
        places.erase(workspaceId, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        sources.eraseWorkspace(workspaceId);
        places.erase(workspaceId, false);
    }

    /**
     * After the Slack content eraser (-200) and before the practices purge (-100), which deletes the reviews. Only the
     * erasers need the purge transaction, so the purge order can be read without one.
     */
    @Override
    public int getOrder() {
        return -150;
    }
}
