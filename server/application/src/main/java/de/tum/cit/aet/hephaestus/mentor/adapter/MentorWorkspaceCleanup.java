package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Removes the workspace's review requests before the reviews and boards are deleted. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorWorkspaceCleanup implements WorkspacePurgeContributor {
    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        jdbc.queryForObject("SELECT public.mentor_erase_workspace(?)", Integer.class, workspaceId);
    }

    @Override
    public int getOrder() {
        return -150;
    }
}
