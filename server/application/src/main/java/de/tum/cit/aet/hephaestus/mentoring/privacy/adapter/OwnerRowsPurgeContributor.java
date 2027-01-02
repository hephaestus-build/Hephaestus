package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Deletes the rows of a purged workspace that belong to many people: captured work and Mentoring Plans. Only the owner
 * function {@code person_row_sweep} reaches the rows of every person.
 */
@Component
@RequiredArgsConstructor
public class OwnerRowsPurgeContributor implements WorkspacePurgeContributor {
    private final JdbcTemplate jdbc;

    /** After the step that locks the submitted versions, the reviews and the results. */
    @Override
    public int getOrder() {
        return -60;
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        jdbc.queryForObject(
                "SELECT public.person_row_sweep('WORKSPACE_PURGE', ?, CAST(NULL AS bigint), CAST(NULL AS timestamptz))",
                Integer.class,
                workspaceId);
    }
}
