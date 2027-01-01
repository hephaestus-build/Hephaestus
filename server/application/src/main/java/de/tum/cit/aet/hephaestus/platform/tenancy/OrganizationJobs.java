package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resolve the directory entry before opening a job's first transaction. A publication stores only the ID. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class OrganizationJobs {
    private static final String DIRECTORY = "SELECT id, host, first_organization FROM organization";
    private static final RowMapper<OrganizationContext> CONTEXT = (row, index) ->
            new OrganizationContext(row.getLong("id"), row.getString("host"), row.getBoolean("first_organization"));
    private final JdbcClient jdbc;

    public Optional<OrganizationContext> active(long organizationId) {
        return jdbc.sql(DIRECTORY + " WHERE id = ? AND state = 'ACTIVE'")
                .param(organizationId)
                .query(CONTEXT)
                .optional();
    }

    public List<OrganizationContext> active() {
        return jdbc.sql(DIRECTORY + " WHERE state = 'ACTIVE' ORDER BY id")
                .query(CONTEXT)
                .list();
    }

    /** Export and erasure remain available when ordinary work stops. */
    public OrganizationContext require(long organizationId) {
        return jdbc.sql(DIRECTORY + " WHERE id = ?")
                .param(organizationId)
                .query(CONTEXT)
                .single();
    }

    /** A privacy sweep must also visit suspended organizations and those awaiting erasure. */
    public List<OrganizationContext> all() {
        return jdbc.sql(DIRECTORY + " ORDER BY id").query(CONTEXT).list();
    }
}
