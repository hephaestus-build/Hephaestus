package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.FirstAdministratorClaim;
import de.tum.cit.aet.hephaestus.organizations.organization.OrganizationAdminController.PendingFirstAdminDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Host discovery precedes the organization binding. Enrollment and claims use their caller's transaction. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OrganizationRows implements FirstAdministratorClaim {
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

    void designate(long server, String subject) {
        jdbc.sql("INSERT INTO first_admin(server_id,subject) VALUES (?,?)")
                .params(server, subject)
                .update();
    }

    Optional<PendingFirstAdminDTO> pendingServer() {
        return jdbc.sql("""
            SELECT p.type,p.base_url FROM first_admin a JOIN login_provider p
              ON p.organization_id=a.organization_id AND p.server_id=a.server_id
             WHERE a.organization_id=current_organization()
            """)
                .query((row, index) -> new PendingFirstAdminDTO(
                        ProviderType.valueOf(Objects.requireNonNull(row.getString("type"))),
                        Objects.requireNonNull(row.getString("base_url"))))
                .optional();
    }

    int reassign(String subject) {
        return jdbc.sql("UPDATE first_admin SET subject=? WHERE organization_id=current_organization()")
                .param(subject)
                .update();
    }

    @Override
    public int claim(long server, String subject) {
        return jdbc.sql("""
                DELETE FROM first_admin
                 WHERE organization_id = current_organization() AND server_id = ? AND subject = ?
                """).params(server, subject).update();
    }

    boolean recordAssignment(long actor, boolean created) {
        jdbc.sql("SELECT set_config('hephaestus.first_admin_actor', ?, true)")
                .param(Long.toString(actor))
                .query(String.class)
                .single();
        return jdbc.sql("SELECT audit_first_admin(?)")
                .param(created)
                .query(Boolean.class)
                .single();
    }
}
