package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import java.util.Set;

/**
 * Whom an organization of one tool makes a member of its workspace, from the stored rows. A GitLab group stands for an
 * organization. Each tool has one bean, which answers nothing for a server of another tool.
 */
public interface ToolOrganizationRoster {
    /**
     * @param accountId the tool's id of the organization
     * @return the ids of the stored users
     */
    Set<Long> people(long connectionId, long serverId, long accountId);
}
