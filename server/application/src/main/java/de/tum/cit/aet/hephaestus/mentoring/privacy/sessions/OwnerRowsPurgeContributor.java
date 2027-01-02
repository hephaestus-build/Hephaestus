package de.tum.cit.aet.hephaestus.mentoring.privacy.sessions;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Deletes the rows of a purged workspace that belong to many people: captured work, programs and workflow
 * conversations. Only the owner function {@code person_row_sweep} reaches the rows of every person.
 */
@Repository
@RequiredArgsConstructor
class OwnerRowsPurgeContributor implements WorkspacePurgeContributor {
    private final JdbcClient jdbc;

    /** After the step that locks the submitted versions, the reviews and the results. */
    @Override
    public int getOrder() {
        return -60;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        jdbc.sql("SELECT public.person_row_sweep('WORKSPACE_PURGE', :workspace, CAST(NULL AS bigint),"
                        + " CAST(NULL AS timestamptz))")
                .param("workspace", workspaceId)
                .query(Integer.class)
                .single();
    }
}
