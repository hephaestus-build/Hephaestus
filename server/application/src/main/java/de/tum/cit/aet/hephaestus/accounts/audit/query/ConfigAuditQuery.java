package de.tum.cit.aet.hephaestus.accounts.audit.query;

import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import org.jspecify.annotations.Nullable;

/** The workspace viewer can read only the history of the workspace that it supplies. */
public interface ConfigAuditQuery {
    /**
     * History for one workspace, newest first. The workspace is a required argument, not a filter:
     * callers cannot widen the result by omitting it.
     */
    CursorPageDTO<ConfigAuditEntryViewDTO> listForWorkspace(
            Long workspaceId, ConfigAuditFilter filter, @Nullable String cursor, int size);

    /** How many of one workspace's changes the filter matches. */
    long countForWorkspace(Long workspaceId, ConfigAuditFilter filter);
}
