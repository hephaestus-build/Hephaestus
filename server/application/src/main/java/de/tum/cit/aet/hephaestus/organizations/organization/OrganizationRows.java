package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Host discovery precedes the organization binding. Enrollment uses the caller's transaction. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OrganizationRows {
    private final JdbcClient jdbc;

    void initialize(String host) {
        jdbc.sql("""
                INSERT INTO organization (host, name, first_organization)
                VALUES (:host, :host, true)
                ON CONFLICT (first_organization) WHERE first_organization DO NOTHING
                """).param("host", host).update();
    }

    Optional<OrganizationContext> forRequest(String host) {
        return jdbc.sql("SELECT id, host, first_organization, state FROM organization WHERE host = ?")
                .param(host)
                .query((row, index) -> new OrganizationContext(
                        row.getLong("id"),
                        row.getString("host"),
                        row.getBoolean("first_organization"),
                        !"ACTIVE".equals(row.getString("state"))))
                .optional();
    }

    long nextId() {
        return jdbc.sql("SELECT nextval(pg_get_serial_sequence('organization','id'))")
                .query(Long.class)
                .single();
    }

    void insert(long id, String name, String host) {
        jdbc.sql("INSERT INTO organization(id,name,host) VALUES (?,?,?)")
                .params(id, name, host)
                .update();
    }

    /** Returns how many passkeys the people of the organization had. */
    long forgetPasskeys(long id) {
        return jdbc.sql("SELECT forget_passkeys(?)")
                .param(id)
                .query(Long.class)
                .single();
    }
}
