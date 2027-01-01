package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.StoredOrganizations;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the organization directory and the workspaces of a bound organization. */
@Repository
@RequiredArgsConstructor
public class OrganizationEntries implements StoredOrganizations {
    private static final String DIRECTORY = "SELECT id, host, first_organization FROM organization";
    private static final RowMapper<OrganizationContext> CONTEXT = (row, index) ->
            new OrganizationContext(row.getLong("id"), row.getString("host"), row.getBoolean("first_organization"));
    private final JdbcClient jdbc;

    @Override
    public Optional<OrganizationContext> active(long organizationId) {
        return jdbc.sql(DIRECTORY + " WHERE id = ? AND state = 'ACTIVE'")
                .param(organizationId)
                .query(CONTEXT)
                .optional();
    }

    @Override
    public Optional<OrganizationContext> active(String host) {
        return jdbc.sql(DIRECTORY + " WHERE host = ? AND state = 'ACTIVE'")
                .param(host.toLowerCase(Locale.ROOT))
                .query(CONTEXT)
                .optional();
    }

    @Override
    public List<OrganizationContext> active() {
        return jdbc.sql(DIRECTORY + " WHERE state = 'ACTIVE' ORDER BY id")
                .query(CONTEXT)
                .list();
    }

    @Override
    public OrganizationContext require(long organizationId) {
        return jdbc.sql(DIRECTORY + " WHERE id = ?")
                .param(organizationId)
                .query(CONTEXT)
                .single();
    }

    @Override
    public List<Long> workspaces(long organizationId) {
        return jdbc.sql("SELECT id FROM workspace WHERE organization_id = ?")
                .param(organizationId)
                .query((row, index) -> row.getLong(1))
                .list();
    }

    @Override
    public List<OrganizationContext> all() {
        return jdbc.sql(DIRECTORY + " ORDER BY id").query(CONTEXT).list();
    }
}
