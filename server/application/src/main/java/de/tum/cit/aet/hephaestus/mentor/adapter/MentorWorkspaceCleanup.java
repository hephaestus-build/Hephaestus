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
 * <p>The Slack purge contributor (order -200) locks every mentor source of the workspace in id order before it erases
 * the Slack rows. This matches the member erasure order. The locks stay held through this contributor (order 10),
 * which ends the remaining requests and erases the teams' mentor rows before the project teams go (order 20).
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
    public void lockWorkspaceSources(long workspaceId) {
        var _ = sources.lockWorkspaceSources(workspaceId);
    }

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
