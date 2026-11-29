package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorWorkspaceErasure;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The mentor rows of a workspace belong to many accounts and teams, so no owner scope reaches them all: owner functions
 * erase them. A Slack disconnect or restore erases the Slack questions through the Slack content eraser, and a
 * workspace purge erases every row here. A second call erases nothing.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MentorWorkspaceCleanup implements MentorWorkspaceErasure, WorkspacePurgeContributor {
    private final MentorSourceRepository sources;

    @Override
    public void eraseSlackRows(long workspaceId) {
        sources.eraseSlack(workspaceId);
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        sources.eraseWorkspace(workspaceId);
    }
}
