package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorPlaceRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorWorkspaceErasure;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The mentor rows of a workspace belong to many accounts and teams, so no owner scope reaches them all: owner functions
 * erase them. A Slack disconnect or restore erases the Slack questions through the Slack content eraser, and a
 * workspace purge erases the Slack questions and the teams' questions. Both erase the Slack places with their answers.
 * A person's app questions and places stay: the account owns its mentoring history, and the workspace is only their
 * work context. The purge ends their open requests and removes their workspace effects. A second call erases nothing.
 *
 * <p>The purge runs this before it deletes the workspace's project teams (order 20). It locks the sources first and by
 * id, as a member's erasure does, so the two wait for each other instead of deadlocking. The team deletion then finds
 * only rows that name no person, which no member's erasure locks.
 */
@Order(10)
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MentorWorkspaceCleanup implements MentorWorkspaceErasure, WorkspacePurgeContributor {
    private final MentorSourceRepository sources;
    private final MentorPlaceRepository places;

    @Override
    public void eraseSlackRows(long workspaceId) {
        sources.eraseSlack(workspaceId);
        places.eraseSlack(workspaceId);
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        sources.eraseWorkspace(workspaceId);
        places.eraseSlack(workspaceId);
    }
}
